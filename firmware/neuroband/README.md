# Firmware NeuroBand

Esboço inicial do firmware da pulseira NeuroBand para ESP32-C3, usando PlatformIO e Arduino.

> **Status:** ainda não compilado nem testado em placa real. Os algoritmos de pulso, HRV, EDA e passos são simplificados e servem como ponto de partida.

## O que faz

- Lê PPG a 100 Hz, movimento a 25 Hz e EDA a 4 Hz.
- A cada 60 s calcula FC, RMSSD, nível e picos de EDA, temperatura, passos e índice de movimento.
- Envia um pacote de 16 bytes pela característica BLE `minute_summary` e guarda 24 h de histórico.
- Recebe comandos: vibrar, ajustar relógio, pedir histórico e receber a linha de base.
- Vibra quando FC e EDA ficam acima da linha de base por 20 min com pouco movimento.


## Como compilar

1. Instale o VS Code e a extensão PlatformIO.
2. Abra esta pasta (`firmware/neuroband`).
3. Conecte o ESP32-C3 por USB e clique em **Upload**.
4. Abra o **Serial Monitor** (115200) para ver as leituras.
5. Teste o BLE com o app **nRF Connect** no celular: procure "NeuroBand".

## Próximos passos

- Testar cada sensor isoladamente antes da integração.
- Calibrar a conversão do GSR para microsiemens com o módulo usado.
- Trocar a detecção de picos do PPG por um algoritmo validado e rejeitar batimentos com artefato de movimento.
- Usar deep sleep entre amostras para atingir 3 dias de bateria.
- Persistir histórico na flash (LittleFS) para não perder dados ao reiniciar.
- Testes de unidade das funções de cálculo com `pio test` (ambiente nativo).
