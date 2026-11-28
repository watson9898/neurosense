# risk-engine

Motor de risco de referência do NeuroSense AI, em Python puro (sem dependências). Implementa o modelo de risco usado pelo app.

## Instalar e testar

```bash
python -m pip install -e ".[dev]"
pytest
```

## Demonstração

```bash
python -m neurosense_risk.demo
```

Imprime 14 dias simulados com o semáforo, a pontuação, a confiança e os motivos.

## Casos para o app (porte TypeScript)

```bash
python -m neurosense_risk.export_fixtures ../app/src/risk/__fixtures__/cases.json
```

O porte em TypeScript deve reproduzir exatamente `score`, `level`, `confidence` e `reasons` desses casos.

## Uso

```python
from neurosense_risk import DailySummary, assess
from datetime import date

hoje = DailySummary(date=date(2026, 11, 5), sleep_hours=4.8, hrv_rmssd=24, meds_taken_ratio=0.5)
r = assess(hoje, historico)  # historico: lista de DailySummary dos dias anteriores
print(r.level, r.score, r.confidence)
for motivo in r.reasons:
    print("-", motivo)
```

## Arquivos

| Arquivo | Função |
|---|---|
| `config.py` | Pesos, limiares e frases (fonte única) |
| `models.py` | `DailySummary` e `RiskAssessment` |
| `baseline.py` | Linha de base pessoal com mediana e MAD |
| `score.py` | Pontuação, nível, regras de segurança, confiança e motivos |
| `synthetic.py` | Dados sintéticos para testes e demo |
| `demo.py` | Demonstração no terminal |
| `export_fixtures.py` | Casos de teste em JSON para o app |
