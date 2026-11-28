// NeuroBand · firmware ESP32-C3 (esboço inicial)
//
// Lê PPG (MAX30102), EDA/GSR (analógico), temperatura da pele (MAX30205)
// e movimento (MPU-6050). A cada 60 s envia um resumo de 16 bytes por BLE
// (característica minute_summary).
//
// ATENÇÃO: este código ainda não foi compilado nem testado em placa real.
// Algoritmos de pulso e HRV são simplificados e precisam de validação.

#include <Arduino.h>
#include <Wire.h>
#include <NimBLEDevice.h>
#include "MAX30105.h"
#include <Adafruit_MPU6050.h>
#include <ClosedCube_MAX30205.h>

// ---------- pinos ----------
constexpr int PIN_SDA = 8;
constexpr int PIN_SCL = 9;
constexpr int PIN_GSR = 2;      // ADC1
constexpr int PIN_MOTOR = 3;    // via transistor
constexpr int PIN_BATT = 4;     // divisor 100k/100k

// ---------- BLE ----------
#define SVC_UUID      "6e5e0001-8d3a-4c1e-9b1a-1b2c3d4e5f60"
#define SUMMARY_UUID  "6e5e0002-8d3a-4c1e-9b1a-1b2c3d4e5f60"
#define COMMAND_UUID  "6e5e0003-8d3a-4c1e-9b1a-1b2c3d4e5f60"
#define HISTORY_UUID  "6e5e0004-8d3a-4c1e-9b1a-1b2c3d4e5f60"

NimBLECharacteristic* summaryChar = nullptr;
NimBLECharacteristic* historyChar = nullptr;
NimBLECharacteristic* batteryChar = nullptr;
bool clientConnected = false;

// ---------- sensores ----------
MAX30105 ppg;
Adafruit_MPU6050 imu;
ClosedCube_MAX30205 skinTemp;
bool hasPpg = false, hasImu = false, hasTemp = false;

// ---------- estado ----------
uint32_t unixOffset = 0;          // ajustado pelo comando 0x02
uint32_t lastMinuteMs = 0;
uint32_t lastPpgMs = 0, lastEdaMs = 0, lastImuMs = 0;

// PPG: detecção de picos simples com limiar adaptativo
float ppgDc = 0, ppgPrev = 0, ppgPrev2 = 0, ppgThresh = 0;
uint32_t lastBeatMs = 0;
constexpr int MAX_RR = 120;
uint16_t rr[MAX_RR];
int rrCount = 0;

// EDA
float edaSum = 0, edaSlow = 0;
int edaCount = 0, edaPeaks = 0;
bool edaRising = false;

// IMU
float motionSum = 0;
int motionCount = 0;
uint16_t steps = 0;
float accPrev = 0;
uint32_t lastStepMs = 0;

// linha de base enviada pelo app (para alerta local)
float baseHr = 0, baseEda = 0;
int stressMinutes = 0;

// histórico de 24 h (1440 minutos)
struct __attribute__((packed)) Summary {
  uint32_t ts;
  uint8_t hr;
  uint16_t rmssd10;
  uint16_t eda100;
  uint8_t edaPeaks;
  int16_t temp100;
  uint16_t steps;
  uint8_t motion;
  uint8_t flags;
};
static_assert(sizeof(Summary) == 16, "Summary deve ter 16 bytes");
constexpr int HISTORY_LEN = 1440;
Summary history[HISTORY_LEN];
int historyHead = 0, historySize = 0;

// ---------- vibração ----------
void vibrate(uint8_t pattern) {
  auto pulse = [](int on, int off) {
    digitalWrite(PIN_MOTOR, HIGH); delay(on);
    digitalWrite(PIN_MOTOR, LOW);  delay(off);
  };
  switch (pattern) {
    case 1: pulse(150, 0); break;                       // suave
    case 2: pulse(150, 150); pulse(150, 0); break;      // duplo
    case 3: for (int i = 0; i < 3; i++) pulse(400, 600); break;  // ritmo de respiração
  }
}

// ---------- BLE callbacks ----------
class ServerCallbacks : public NimBLEServerCallbacks {
  void onConnect(NimBLEServer*) override { clientConnected = true; }
  void onDisconnect(NimBLEServer*) override {
    clientConnected = false;
    NimBLEDevice::startAdvertising();
  }
};

void sendHistory();

class CommandCallbacks : public NimBLECharacteristicCallbacks {
  void onWrite(NimBLECharacteristic* c) override {
    std::string v = c->getValue();
    if (v.empty()) return;
    switch ((uint8_t)v[0]) {
      case 0x01: vibrate(v.size() > 1 ? (uint8_t)v[1] : 1); break;
      case 0x02:
        if (v.size() >= 5) {
          uint32_t t; memcpy(&t, v.data() + 1, 4);
          unixOffset = t - millis() / 1000;
        }
        break;
      case 0x03: sendHistory(); break;
      case 0x05:  // linha de base: hr (uint8), eda*100 (uint16)
        if (v.size() >= 4) {
          baseHr = (uint8_t)v[1];
          uint16_t e; memcpy(&e, v.data() + 2, 2);
          baseEda = e / 100.0f;
        }
        break;
    }
  }
};

void setupBle() {
  NimBLEDevice::init("NeuroBand");
  NimBLEDevice::setPower(ESP_PWR_LVL_N0);  // menor potência para economizar bateria
  NimBLEServer* server = NimBLEDevice::createServer();
  server->setCallbacks(new ServerCallbacks());

  NimBLEService* svc = server->createService(SVC_UUID);
  summaryChar = svc->createCharacteristic(SUMMARY_UUID, NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::NOTIFY);
  historyChar = svc->createCharacteristic(HISTORY_UUID, NIMBLE_PROPERTY::NOTIFY);
  NimBLECharacteristic* cmd = svc->createCharacteristic(COMMAND_UUID, NIMBLE_PROPERTY::WRITE);
  cmd->setCallbacks(new CommandCallbacks());
  svc->start();

  NimBLEService* batt = server->createService("180F");
  batteryChar = batt->createCharacteristic("2A19", NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::NOTIFY);
  batt->start();

  NimBLEAdvertising* adv = NimBLEDevice::getAdvertising();
  adv->addServiceUUID(SVC_UUID);
  adv->start();
}

// ---------- leitura dos sensores ----------
void samplePpg() {
  if (!hasPpg) return;
  float ir = ppg.getIR();
  if (ir < 50000) { ppgPrev2 = ppgPrev = 0; return; }  // dedo/pulso ausente
  ppgDc = ppgDc * 0.95f + ir * 0.05f;   // remove componente contínua
  float ac = ir - ppgDc;
  ppgThresh = ppgThresh * 0.98f + fabsf(ac) * 0.02f;
  // pico local acima do limiar
  if (ppgPrev > ppgPrev2 && ppgPrev > ac && ppgPrev > ppgThresh * 0.6f) {
    uint32_t now = millis();
    uint32_t interval = now - lastBeatMs;
    if (interval > 300 && interval < 2000) {   // 30 a 200 bpm
      if (rrCount < MAX_RR) rr[rrCount++] = interval;
    }
    lastBeatMs = now;
  }
  ppgPrev2 = ppgPrev;
  ppgPrev = ac;
}

void sampleEda() {
  float v = analogRead(PIN_GSR) * 3.3f / 4095.0f;
  // Conversão aproximada para microsiemens: depende do módulo. Calibrar!
  float microS = v > 0.01f ? v * 2.0f : 0;
  edaSum += microS; edaCount++;
  float prevSlow = edaSlow;
  edaSlow = edaSlow * 0.9f + microS * 0.1f;
  bool rising = microS > edaSlow + 0.05f;
  if (rising && !edaRising) edaPeaks++;
  edaRising = rising;
  (void)prevSlow;
}

void sampleImu() {
  if (!hasImu) return;
  sensors_event_t a, g, t;
  imu.getEvent(&a, &g, &t);
  float mag = sqrtf(a.acceleration.x * a.acceleration.x +
                    a.acceleration.y * a.acceleration.y +
                    a.acceleration.z * a.acceleration.z);
  float dyn = fabsf(mag - 9.81f);
  motionSum += dyn; motionCount++;
  uint32_t now = millis();
  if (accPrev < 11.0f && mag >= 11.0f && now - lastStepMs > 300) {  // contador de passos simples
    steps++; lastStepMs = now;
  }
  accPrev = mag;
}

// ---------- resumo por minuto ----------
Summary buildSummary() {
  Summary s{};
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
    float rmssd = sqrtf(sq / (rrCount - 1));
    s.rmssd10 = (uint16_t)constrain(rmssd * 10, 0, 65535);
  } else {
    flags |= 0x01;  // sinal de pulso ausente ou ruim
  }

  float eda = edaCount ? edaSum / edaCount : 0;
  s.eda100 = (uint16_t)constrain(eda * 100, 0, 65535);
  s.edaPeaks = (uint8_t)min(edaPeaks, 255);
  s.temp100 = hasTemp ? (int16_t)(skinTemp.readTemperature() * 100) : 0;
  s.steps = steps;
  s.motion = (uint8_t)constrain(motionCount ? motionSum / motionCount * 50 : 0, 0, 255);

  float vBatt = analogRead(PIN_BATT) * 3.3f / 4095.0f * 2.0f;
  if (vBatt < 3.5f) flags |= 0x02;
  s.flags = flags;

  // zera acumuladores
  rrCount = 0; edaSum = 0; edaCount = 0; edaPeaks = 0;
  motionSum = 0; motionCount = 0; steps = 0;
  return s;
}

void storeHistory(const Summary& s) {
  history[historyHead] = s;
  historyHead = (historyHead + 1) % HISTORY_LEN;
  if (historySize < HISTORY_LEN) historySize++;
}

void sendHistory() {
  if (!clientConnected) return;
  int start = (historyHead - historySize + HISTORY_LEN) % HISTORY_LEN;
  for (int i = 0; i < historySize; i++) {
    historyChar->setValue((uint8_t*)&history[(start + i) % HISTORY_LEN], sizeof(Summary));
    historyChar->notify();
    delay(8);
  }
}

// Alerta local: FC 15% e EDA 30% acima da linha de base por 20 min, com pouco movimento
void checkLocalAlert(const Summary& s) {
  if (baseHr <= 0 || baseEda <= 0 || (s.flags & 0x01)) { stressMinutes = 0; return; }
  bool stressed = s.hr > baseHr * 1.15f && s.eda100 / 100.0f > baseEda * 1.30f && s.motion < 40;
  stressMinutes = stressed ? stressMinutes + 1 : 0;
  if (stressMinutes == 20) {
    vibrate(1);
    stressMinutes = 0;
  }
}

// ---------- setup / loop ----------
void setup() {
  Serial.begin(115200);
  pinMode(PIN_MOTOR, OUTPUT);
  digitalWrite(PIN_MOTOR, LOW);
  analogReadResolution(12);
  Wire.begin(PIN_SDA, PIN_SCL);

  hasPpg = ppg.begin(Wire, I2C_SPEED_FAST);
  if (hasPpg) ppg.setup(0x1F, 4, 2, 100, 411, 4096);  // LED, média, modo, taxa 100 Hz
  hasImu = imu.begin(0x68, &Wire);
  if (hasImu) imu.setAccelerometerRange(MPU6050_RANGE_4_G);
  skinTemp.begin(0x48);
  hasTemp = true;  // TODO: verificar presença do MAX30205

  Serial.printf("PPG:%d IMU:%d TEMP:%d\n", hasPpg, hasImu, hasTemp);
  setupBle();
  vibrate(2);
  lastMinuteMs = millis();
}

void loop() {
  uint32_t now = millis();
  if (now - lastPpgMs >= 10)  { lastPpgMs = now; samplePpg(); }   // 100 Hz
  if (now - lastImuMs >= 40)  { lastImuMs = now; sampleImu(); }   // 25 Hz
  if (now - lastEdaMs >= 250) { lastEdaMs = now; sampleEda(); }   // 4 Hz

  if (now - lastMinuteMs >= 60000) {
    lastMinuteMs = now;
    Summary s = buildSummary();
    storeHistory(s);
    checkLocalAlert(s);
    if (clientConnected) {
      summaryChar->setValue((uint8_t*)&s, sizeof(s));
      summaryChar->notify();
    }
    Serial.printf("hr=%u rmssd=%.1f eda=%.2f temp=%.2f steps=%u flags=%u\n",
                  s.hr, s.rmssd10 / 10.0, s.eda100 / 100.0, s.temp100 / 100.0, s.steps, s.flags);
  }
}
