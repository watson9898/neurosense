"""Demonstração: 14 dias simulados após o período de aprendizagem.

Rode com: python -m neurosense_risk.demo
"""

from __future__ import annotations

from .score import assess
from .synthetic import generate

ICON = {"baixo": "VERDE   ", "moderado": "AMARELO ", "alto": "VERMELHO"}


def main() -> None:
    stress = {30: 0.5, 31: 1.0, 32: 0.8, 37: 0.4, 40: 1.0}
    days = generate(days=42, sensors="neuroband", stress_days=stress)
    print("NeuroSense AI · demonstração com dados sintéticos (não são dados reais)\n")
    print(f"{'Data':<11} {'Nível':<9} {'Pont.':>5}  {'Conf.':<6} Motivos")
    print("-" * 100)
    for i in range(28, 42):
        r = assess(days[i], days[:i])
        motivos = " | ".join(r.reasons) if r.reasons else "Perto do seu normal."
        print(f"{r.date.isoformat():<11} {ICON[r.level]:<9} {r.score:>5}  {r.confidence:<6} {motivos}")


if __name__ == "__main__":
    main()
