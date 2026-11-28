// NeuroBand - versao de simulacao para Tinkercad Circuits (Arduino Uno)
//
// O Tinkercad nao tem ESP32, MAX30102, MPU-6050, MAX30205 nem BLE.
// Esta versao troca os sensores por componentes simulaveis e mantem a logica
// do firmware real (firmware/neuroband/src/main.cpp):
//   - resumo de 16 bytes por "minuto" (mesmo formato do firmware NeuroBand)
//   - comandos (vibrar, relogio, historico, linha de base) pelo Monitor Serial
//   - alerta local: FC > base +15% E EDA > base +30% por 20 min, movimento baixo
//
// Mapeamento de sensores:
//   A0  potenciometro  -> frequencia cardiaca simulada (gera batimentos/RR)
//   A1  potenciometro  -> EDA / GSR simulada (0 a 20 uS)
//   A2  TMP36          -> temperatura da pele
//   A3  potenciometro  -> intensidade de movimento (IMU simulado)
//   A4/A5              -> LCD 16x2 I2C (no lugar do app)
//   D3  botao          -> registrar linha de base com os valores atuais
//   D4/D5/D6           -> LEDs verde / amarelo / vermelho
//   D7  transistor NPN -> motor de vibracao (diodo em antiparalelo)
//
// Tempo comprimido: 1 "minuto" do NeuroBand = SIM_MINUTE_MS de tempo real.
// Isto e uma simulacao de demonstracao, nao um dispositivo de saude.
//
// Observacoes de compatibilidade com o Tinkercad:
//   - O compilador do Tinkercad gera codigo grande; com a biblioteca
//     Adafruit_LiquidCrystal (~18 KB) o programa passa dos 32 KB do Uno e o
//     Tinkercad responde apenas "invalid header file". Por isso o LCD usa o
//     driver minimo TinyLcd abaixo, e o codigo evita snprintf, String e
//     Serial.print(float).
//   - Funcoes nao recebem nem retornam a struct Summary (o pre-processador do
//     Arduino gera prototipos antes da struct); usam a variavel global "cur".

#include <Wire.h>

// ---------- pinos ----------
const int PIN_HR     = A0;
const int PIN_GSR    = A1;
const int PIN_TEMP   = A2;
const int PIN_MOTION = A3;
// (ordem escolhida para a fiação da protoboard não ter cruzamentos)
const int PIN_BUTTON = 3;
const int PIN_GREEN  = 4;
const int PIN_YELLOW = 5;
const int PIN_RED    = 6;
const int PIN_MOTOR  = 7;

// ---------- parametros (mesmos limiares do firmware NeuroBand) ----------
const unsigned long SIM_MINUTE_MS = 5000UL;  // 1 min simulado = 5 s reais
const float HR_ALERT_RATIO  = 1.15f;         // FC 15% acima da base
const float EDA_ALERT_RATIO = 1.30f;         // EDA 30% acima da base
const uint8_t MOTION_LOW    = 40;            // abaixo disto = "parado"
const int ALERT_MINUTES     = 20;            // minutos seguidos para alertar

// Driver minimo do LCD 16x2 I2C (expansor MCP23008, endereco 0x20).
// Pinos do MCP23008 no modulo: GP1=RS, GP2=E, GP3..GP6=D4..D7, GP7=luz de fundo.
class TinyLcd : public Print {
 public:
  using Print::write;
  void begin(uint8_t, uint8_t) {
    Wire.begin();
    reg(0x00, 0x00);               // IODIR: todos os pinos como saida
    delay(50);
    nibble(0x03, false); delay(5);
    nibble(0x03, false); delay(1);
    nibble(0x03, false);
    nibble(0x02, false);           // modo 4 bits
    send(0x28, false);             // 2 linhas, fonte 5x8
    send(0x0C, false);             // display ligado, sem cursor
    send(0x06, false);             // escrita da esquerda para a direita
    clear();
  }
  void setBacklight(uint8_t on) { light = on ? 0x80 : 0; reg(0x09, light); }
  void setCursor(uint8_t col, uint8_t row) { send(0x80 | (col + (row ? 0x40 : 0)), false); }
  void clear() { send(0x01, false); delay(2); }
  size_t write(uint8_t ch) override { send(ch, true); return 1; }

 private:
  uint8_t light = 0x80;
  void reg(uint8_t r, uint8_t v) {
    Wire.beginTransmission(0x20);
    Wire.write(r); Wire.write(v);
    Wire.endTransmission();
  }
  void nibble(uint8_t n, bool rs) {
    uint8_t v = light | (rs ? 0x02 : 0) | ((n & 0x0F) << 3);
    reg(0x09, v);                  // dados com E baixo
    reg(0x09, v | 0x04);           // E alto
    reg(0x09, v);                  // E baixo: LCD captura o nibble
    delayMicroseconds(100);
  }
  void send(uint8_t b, bool rs) { nibble(b >> 4, rs); nibble(b, rs); }
};

TinyLcd lcd;

// ---------- pacote minute_summary (16 bytes, little-endian) ----------
struct __attribute__((packed)) Summary {
  uint32_t ts;
  uint8_t  hr;
  uint16_t rmssd10;
  uint16_t eda100;
  uint8_t  edaPeaks;
  int16_t  temp100;
  uint16_t steps;
  uint8_t  motion;
  uint8_t  flags;
};

Summary cur;  // resumo do minuto atual

// historico reduzido (o Uno tem so 2 KB de RAM; o ESP32 guarda 1440)
const int HISTORY_LEN = 24;
Summary history[HISTORY_LEN];
int historyHead = 0, historySize = 0;

// ---------- estado ----------
uint32_t unixOffset = 0;
unsigned long lastMinuteMs = 0, lastEdaMs = 0, lastImuMs = 0, lastLcdMs = 0;

// PPG simulado: batimentos gerados em "tempo simulado"
const int MAX_RR = 200;
uint16_t rr[MAX_RR];
int rrCount = 0;
float simBeatClock = 0;       // ms simulados ate o proximo batimento
unsigned long lastBeatRealMs = 0;
uint16_t lastRr = 800;
bool pulsePresent = true;

// EDA
float edaSum = 0, edaSlow = 0, edaNow = 0;
int edaCount = 0, edaPeaks = 0;
bool edaRising = false;

// movimento
float motionSum = 0;
int motionCount = 0;
float stepAccumulator = 0;
uint16_t steps = 0;

// linha de base (normalmente enviada pelo app uma vez por dia)
float baseHr = 0, baseEda = 0;
int stressMinutes = 0;
bool alertActive = false;
Summary lastSummary;
bool hasSummary = false;

// ---------- vibracao ----------
void pulseMotor(int on, int off) {
  digitalWrite(PIN_MOTOR, HIGH); delay(on);
  digitalWrite(PIN_MOTOR, LOW);  delay(off);
}

void vibrate(uint8_t pattern) {
  switch (pattern) {
    case 1: pulseMotor(150, 0); break;                              // suave
    case 2: pulseMotor(150, 150); pulseMotor(150, 0); break;        // duplo
    case 3: for (int i = 0; i < 3; i++) pulseMotor(400, 600); break; // respiracao
  }
}

// ---------- leituras simuladas ----------
float readTargetBpm() {
  int raw = analogRead(PIN_HR);
  pulsePresent = raw > 30;            // potenciometro no minimo = pulseira fora do pulso
  return 50.0f + raw * (100.0f / 1023.0f);   // 50 a 150 bpm
}

// Gera intervalos RR. A variabilidade diminui com FC alta (comportamento tipico
// sob estresse), apenas para a demonstracao mostrar o RMSSD mudando.
void simulatePulse(unsigned long now) {
  unsigned long dtReal = now - lastBeatRealMs;
  lastBeatRealMs = now;
  if (!pulsePresent) { readTargetBpm(); return; }
  float speed = 60000.0f / SIM_MINUTE_MS;     // fator de compressao do tempo
  simBeatClock -= dtReal * speed;
  while (simBeatClock <= 0) {
    float bpm = readTargetBpm();
    float meanRr = 60000.0f / bpm;
    int jitter = (int)constrain(map((long)bpm, 50, 150, 45, 6), 6, 45);
    long interval = (long)meanRr + random(-jitter, jitter + 1);
    if (interval > 300 && interval < 2000 && rrCount < MAX_RR) rr[rrCount++] = interval;
    lastRr = interval;
    simBeatClock += interval;
  }
}

void sampleEda() {
  edaNow = analogRead(PIN_GSR) * (20.0f / 1023.0f);   // 0 a 20 uS
  edaSum += edaNow; edaCount++;
  edaSlow = edaSlow * 0.9f + edaNow * 0.1f;            // componente tonica
  bool rising = edaNow > edaSlow + 0.05f;              // resposta fasica (pico)
  if (rising && !edaRising) edaPeaks++;
  edaRising = rising;
}

float readSkinTemp() {
  float v = analogRead(PIN_TEMP) * (5.0f / 1023.0f);
  return (v - 0.5f) * 100.0f;   // TMP36: 10 mV/C, 500 mV a 0 C
}

void sampleMotion() {
  float m = analogRead(PIN_MOTION) / 4.0f;   // 0 a 255
  motionSum += m; motionCount++;
  // passos estimados: acima de "andando devagar" gera passos proporcionais
  if (m > 60) stepAccumulator += (m - 60) / 195.0f * 2.0f;
  while (stepAccumulator >= 1.0f) { steps++; stepAccumulator -= 1.0f; }
}

// ---------- resumo por minuto ----------
void buildSummary() {
  Summary& s = cur;
  memset(&s, 0, sizeof(s));
  s.ts = unixOffset + millis() / 1000;
  uint8_t flags = 0;

  if (rrCount >= 10) {
    float sum = 0;
    for (int i = 0; i < rrCount; i++) sum += rr[i];
    float meanRr = sum / rrCount;
    s.hr = (uint8_t)constrain(60000.0f / meanRr, 0, 255);
    float sq = 0;
    for (int i = 1; i < rrCount; i++) {
      float d = (float)rr[i] - rr[i - 1];
      sq += d * d;
    }
    s.rmssd10 = (uint16_t)constrain(sqrt(sq / (rrCount - 1)) * 10.0f, 0, 65535);
  } else {
    flags |= 0x01;   // pulso ausente ou sinal ruim
  }

  float eda = edaCount ? edaSum / edaCount : 0;
  s.eda100   = (uint16_t)constrain(eda * 100.0f, 0, 65535);
  s.edaPeaks = (uint8_t)min(edaPeaks, 255);
  s.temp100  = (int16_t)constrain(readSkinTemp() * 100.0f, -32000, 32000);
  s.steps    = steps;
  s.motion   = (uint8_t)constrain(motionCount ? motionSum / motionCount : 0, 0, 255);
  s.flags    = flags;

  rrCount = 0; edaSum = 0; edaCount = 0; edaPeaks = 0;
  motionSum = 0; motionCount = 0; steps = 0;
}

void storeHistory() {
  history[historyHead] = cur;
  historyHead = (historyHead + 1) % HISTORY_LEN;
  if (historySize < HISTORY_LEN) historySize++;
}

void printHex(const uint8_t* p) {
  for (unsigned i = 0; i < sizeof(Summary); i++) {
    if (p[i] < 0x10) Serial.print('0');
    Serial.print(p[i], HEX);
    if (i < sizeof(Summary) - 1) Serial.print(' ');
  }
}

// imprime inteiro com casas decimais fixas (evita Serial.print(float), que ocupa muita flash)
void printDec(long v, uint8_t dec) {
  if (v < 0) { Serial.print('-'); v = -v; }
  long p = 1;
  for (uint8_t i = 0; i < dec; i++) p *= 10;
  Serial.print(v / p);
  if (dec) {
    Serial.print('.');
    long f = v % p;
    for (long q = p / 10; q > 1 && f < q; q /= 10) Serial.print('0');
    Serial.print(f);
  }
}

void printSummary() {
  const Summary& s = cur;
  Serial.print(F("[resumo] ts=")); Serial.print(s.ts);
  Serial.print(F(" fc="));     Serial.print(s.hr);
  Serial.print(F(" rmssd="));  printDec(s.rmssd10, 1);
  Serial.print(F(" eda="));    printDec(s.eda100, 2);
  Serial.print(F(" picos="));  Serial.print(s.edaPeaks);
  Serial.print(F(" temp="));   printDec(s.temp100 / 10, 1);
  Serial.print(F(" passos=")); Serial.print(s.steps);
  Serial.print(F(" mov="));    Serial.print(s.motion);
  Serial.print(F(" flags="));  Serial.println(s.flags);
  Serial.print(F("[ble] "));   printHex((const uint8_t*)&s); Serial.println();
}

void sendHistory() {
  Serial.print(F("[historico] ")); Serial.print(historySize); Serial.println(F(" resumos"));
  int start = (historyHead - historySize + HISTORY_LEN) % HISTORY_LEN;
  for (int i = 0; i < historySize; i++) {
    Serial.print(F("  ")); printHex((const uint8_t*)&history[(start + i) % HISTORY_LEN]); Serial.println();
  }
}

// ---------- linha de base ----------
void setBaseline(float hr, float eda) {
  baseHr = hr; baseEda = eda; stressMinutes = 0; alertActive = false;
  Serial.print(F("[base] fc=")); Serial.print((int)baseHr);
  Serial.print(F(" eda="));      printDec((long)(baseEda * 100), 2);
  Serial.println();
  vibrate(2);
}

void captureBaselineFromCurrent() {
  if (hasSummary && !(lastSummary.flags & 0x01)) {
    setBaseline(lastSummary.hr, lastSummary.eda100 / 100.0f);
  } else {
    setBaseline(readTargetBpm(), edaNow);
  }
}

// ---------- alerta local ----------
void checkLocalAlert() {
  const Summary& s = cur;
  if (baseHr <= 0 || baseEda <= 0 || (s.flags & 0x01)) { stressMinutes = 0; return; }
  bool elevated = s.hr > baseHr * HR_ALERT_RATIO &&
                  s.eda100 / 100.0f > baseEda * EDA_ALERT_RATIO &&
                  s.motion < MOTION_LOW;
  stressMinutes = elevated ? stressMinutes + 1 : 0;
  if (!elevated) alertActive = false;
  if (stressMinutes >= ALERT_MINUTES && !alertActive) {
    alertActive = true;
    Serial.println(F("[alerta] Sinais acima do seu normal por 20 min. Que tal uma pausa?"));
    vibrate(1);
    stressMinutes = 0;
  }
}

// ---------- LEDs e LCD ----------
void updateLeds() {
  bool elevated = stressMinutes > 0;
  digitalWrite(PIN_GREEN,  !alertActive && !elevated);
  digitalWrite(PIN_YELLOW, !alertActive && elevated);
  digitalWrite(PIN_RED,    alertActive);
}

// escreve numero com largura fixa (sem snprintf, que ocupa muita flash)
void lcdNum(int v, uint8_t width) {
  uint8_t digits = 1;
  for (int t = abs(v); t >= 10; t /= 10) digits++;
  if (v < 0) digits++;
  while (digits++ < width) lcd.print(' ');
  lcd.print(v);
}

void updateLcd() {
  lcd.setCursor(0, 0);
  if (alertActive) {
    lcd.print(F("Pausa sugerida  "));
    lcd.setCursor(0, 1);
    lcd.print(F("Respire devagar "));
    return;
  }
  int bpm = pulsePresent ? (int)(60000L / lastRr) : 0;
  int rmssd = hasSummary ? lastSummary.rmssd10 / 10 : 0;
  lcd.print(F("FC")); lcdNum(bpm, 3);
  lcd.print(F("  HRV")); lcdNum(rmssd, 3); lcd.print(F("ms "));
  lcd.setCursor(0, 1);
  int edaX10 = (int)(edaNow * 10);
  lcd.print(F("EDA")); lcdNum(edaX10 / 10, 2); lcd.print('.'); lcd.print(edaX10 % 10);
  if (baseHr <= 0) {
    lcd.print(F(" sem base"));
  } else {
    int tX10 = (int)(readSkinTemp() * 10);
    lcd.print(F(" T")); lcdNum(tX10 / 10, 2); lcd.print('.'); lcd.print(abs(tX10 % 10));
    lcd.print(' '); lcdNum(stressMinutes, 2);
  }
}

// ---------- comandos (simulam a caracteristica BLE "command") ----------
// V<p>         vibrar (1 suave, 2 duplo, 3 respiracao)   ex.: V3
// T<unix>      sincronizar relogio                        ex.: T1762300000
// H            pedir historico
// B<fc>,<eda>  receber linha de base                      ex.: B72,3.50
// B            usar os valores atuais como linha de base
void printHelp() {
  Serial.println(F("Comandos: V<1-3>, T<unix>, H, B ou B<fc>,<eda>"));
}

// "12.34" -> 1234 (centesimos), sem atof
long parseHundredths(const char* p) {
  long v = atol(p) * 100;
  const char* d = strchr(p, '.');
  if (d && isdigit(d[1])) {
    v += (d[1] - '0') * 10;
    if (isdigit(d[2])) v += d[2] - '0';
  }
  return v;
}

void handleSerial() {
  if (!Serial.available()) return;
  delay(20);                       // espera o resto da linha chegar
  char buf[24];
  uint8_t n = 0;
  while (Serial.available()) {
    char ch = Serial.read();
    if (ch != '\n' && ch != '\r' && n < sizeof(buf) - 1) buf[n++] = ch;
  }
  buf[n] = 0;
  if (n == 0) return;
  char c = toupper(buf[0]);
  const char* arg = buf + 1;
  switch (c) {
    case 'V': vibrate(*arg ? atoi(arg) : 1); break;
    case 'T': unixOffset = strtoul(arg, 0, 10) - millis() / 1000;
              Serial.println(F("[relogio] sincronizado")); break;
    case 'H': sendHistory(); break;
    case 'B': {
      const char* comma = strchr(arg, ',');
      if (comma) setBaseline(atoi(arg), parseHundredths(comma + 1) / 100.0f);
      else captureBaselineFromCurrent();
      break;
    }
    default: printHelp();
  }
}

// ---------- setup / loop ----------
void setup() {
  Serial.begin(9600);
  pinMode(PIN_MOTOR, OUTPUT);
  pinMode(PIN_GREEN, OUTPUT);
  pinMode(PIN_YELLOW, OUTPUT);
  pinMode(PIN_RED, OUTPUT);
  pinMode(PIN_BUTTON, INPUT_PULLUP);
  randomSeed(analogRead(A1) ^ analogRead(A3));

  lcd.begin(16, 2);
  lcd.setBacklight(1);
  lcd.print(F("NeuroBand"));
  lcd.setCursor(0, 1);
  lcd.print(F("simulacao"));

  Serial.println(F("NeuroBand (simulacao Tinkercad) iniciada."));
  printHelp();
  vibrate(2);
  lastMinuteMs = lastBeatRealMs = millis();
  delay(800);
  lcd.clear();
}

void loop() {
  unsigned long now = millis();
  simulatePulse(now);
  if (now - lastEdaMs >= 250) { lastEdaMs = now; sampleEda(); }      // 4 Hz
  if (now - lastImuMs >= 100) { lastImuMs = now; sampleMotion(); }   // 10 Hz

  static bool lastButton = HIGH;
  bool button = digitalRead(PIN_BUTTON);
  if (lastButton == HIGH && button == LOW) captureBaselineFromCurrent();
  lastButton = button;

  handleSerial();

  if (now - lastMinuteMs >= SIM_MINUTE_MS) {
    lastMinuteMs = now;
    buildSummary();
    lastSummary = cur; hasSummary = true;
    storeHistory();
    checkLocalAlert();
    printSummary();
  }

  if (now - lastLcdMs >= 500) {
    lastLcdMs = now;
    updateLeds();
    updateLcd();
  }
}
