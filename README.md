# NeuroSense AI

**A previsão do tempo da mente.** Um aplicativo de celular que junta dados do smartphone, de um smartwatch e de uma pulseira própria (NeuroBand) para estimar, toda manhã, se o dia tem risco aumentado de crise de ansiedade (e, em fase experimental, de crise epiléptica). O app lembra a medicação, sugere pausas e respiração guiada com biofeedback, avisa um contato de confiança e ensina a pessoa a reconhecer os próprios sinais.

Público principal: trabalhadores que vivem sob estresse e não têm condições de pagar acompanhamento particular com psicólogo e psiquiatra.

> O NeuroSense AI não diagnostica e não substitui profissionais de saúde.

---

## Como testar

App Android: veja `android/README.md`.

Motor de risco:

```bash
cd risk-engine
python -m pip install -e ".[dev]"
pytest
python -m neurosense_risk.demo
```

## O que tem aqui

| Pasta / arquivo | Conteúdo |
|---|---|
| `android/` | App nativo Android (Kotlin/Compose) e app do relógio Wear OS |
| `risk-engine/` | Motor de risco em Python, **funcionando e testado**, com dados sintéticos |
| `firmware/neuroband/` | Esboço do firmware ESP32 do NeuroBand (PlatformIO) |

## Status

| Parte | Situação |
|---|---|
| Motor de risco (regras + linha de base pessoal) | Pronto, com testes |
| Firmware NeuroBand | Esboço, ainda não compilado em placa real; simulação no Tinkercad pronta (`firmware/tinkercad/`) |
| App Android nativo (`android/app`) | v0.3.0: tela inicial única com leituras ao vivo, linha do tempo, remédios, contexto (comida, hábitos, lugar) e motor de correlação. Ver `android/README.md` |
| App do Galaxy Watch (`android/wear`) | v0.3.0: lê batimento e movimento, mostra na tela do relógio, envia ao celular e tem o botão "Senti algo". Compila; falta validar no relógio real |
| Backend | Não há: os dados ficam só no celular |


