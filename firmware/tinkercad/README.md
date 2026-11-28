# NeuroBand no Tinkercad Circuits

Simulação do NeuroBand para demonstrar o hardware sem comprar componentes.
Projeto no Tinkercad: **"NeuroBand - NeuroSense AI"** (painel → Circuitos).

O Tinkercad não tem ESP32, MAX30102, MPU-6050, MAX30205 nem BLE, então:

| No NeuroBand real | No Tinkercad | Pino Uno |
|---|---|---|
| ESP32-C3 | Arduino Uno R3 | — |
| MAX30102 (pulso/HRV) | Potenciômetro "FC" (gera batimentos com variabilidade) | A0 |
| Sensor GSR/EDA | Potenciômetro "EDA" (0–20 µS) | A1 |
| MAX30205 (temperatura) | Sensor de temperatura TMP36 | A2 |
| MPU-6050 (movimento) | Potenciômetro "Movimento" | A3 |
| App no celular (BLE) | LCD 16x2 I2C (MCP23008, 0x20) + Monitor Serial | SDA/SCL (= A4/A5) |
| Linha de base enviada pelo app | Botão | D3 |
| Semáforo do app | LEDs verde / amarelo / vermelho | D4 / D5 / D6 |
| Motor de vibração | Motor de vibração + NPN + diodo | D7 |

## Montagem (protoboard, estilo placa)

Fios em linhas retas com dobras em ângulo, sem cruzamentos; cada sinal tem sua cor.

| Coluna da protoboard | Componente | Ligações |
|---|---|---|
| 2–4 | Potenciômetro FC | 2 → +5V, 3 → **A0** (laranja), 4 → GND |
| 8–10 | Potenciômetro EDA | 8 → +5V, 9 → **A1** (amarelo), 10 → GND |
| 14–16 | TMP36 | 14 → GND, 15 → **A2** (verde), 16 → +5V |
| 20–22 | Potenciômetro Movimento | 20 → +5V, 21 → **A3** (azul), 22 → GND |
| 26 / 28 | Botão (atravessa o canal) | 26 → **D3**, 28 → GND (pull-up interno) |
| 30–34 | 220 Ω + LED verde | 30 → **D4**, catodo (33) → GND |
| 35–39 | 220 Ω + LED amarelo | 35 → **D5**, catodo (38) → GND |
| 40–44 | 220 Ω + LED vermelho | 40 → **D6**, catodo (43) → GND |
| 46–50 | Diodo 1N4148 | catodo (46) → +5V, anodo (50) = coletor |
| 49–50 | Motor de vibração | + (49) → coluna 46 (+5V), − (50) → coletor |
| 50–52 | Transistor NPN | C (50), B (51), E (52) → GND |
| 51–55 | 1 kΩ (base) | 55 → **D7** |
| — | LCD I2C | GND/SDA/SCL → conector superior do Uno; VCC → trilho + |
| 59 / 60 | Pontes | ligam os trilhos +/− de cima com os de baixo |

## Código

`neuroband_tinkercad.ino` (já está no projeto do Tinkercad, em **Código → Texto**).

Por que não usa a biblioteca `Adafruit_LiquidCrystal`: no Tinkercad ela ocupa ~18 KB
e, junto com o resto, passa dos 32 KB do Uno; o Tinkercad só responde "invalid
header file". O código traz um driver mínimo do LCD (`TinyLcd`) e evita
`snprintf`, `String` e `Serial.print(float)`.

## Roteiro de demonstração (≈ 3 min)

1. **Iniciar simulação** e abrir o **Monitor Serial**.
2. Gire FC (~80 bpm) e EDA (~20%). Movimento em 0. TMP36 em 33 °C.
3. **Aperte o botão** (ou digite `B80,4` no serial): grava a linha de base; motor vibra 2×.
4. Suba FC e EDA bem acima da base: LED **amarelo**, contador no canto do LCD sobe.
5. Após 20 "minutos" (1 min simulado = 5 s), LED **vermelho**, LCD "Pausa sugerida",
   motor vibra e o serial mostra `[alerta]`.
6. Suba o Movimento: o alerta não dispara (movimento indica exercício).
7. Serial: `H` = histórico (pacotes de 16 bytes em hex, mesmo formato do BLE),
   `V3` = vibração no ritmo de respiração, `T<unix>` = acerta o relógio.

## Limitações

- Pulso e HRV são **sintéticos** (o potenciômetro define a FC média; o código gera
  intervalos RR com variação aleatória menor em FC alta).
- Histórico de 24 resumos (o Uno tem 2 KB de RAM; o ESP32 guarda 1440).
- Sem leitura de bateria (bit 1 de `flags` sempre 0).
- Não é dispositivo médico e não diagnostica nada.
