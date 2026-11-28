"""Exporta casos de teste em JSON para o porte TypeScript do app.

Rode com: python -m neurosense_risk.export_fixtures [saida.json]
O app deve reproduzir exatamente score, level, confidence e reasons.
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

from .score import assess
from .synthetic import generate

CASES = {
    "neuroband_estresse": dict(sensors="neuroband", stress_days={30: 1.0}),
    "relogio_normal": dict(sensors="watch"),
    "so_celular_sem_checkin": dict(sensors="phone", checkin=False, stress_days={30: 0.8}),
    "aprendendo": dict(sensors="watch", days=10),
}


def build() -> list[dict]:
    out = []
    for name, kw in CASES.items():
        days = generate(days=kw.pop("days", 31), **kw)
        target = len(days) - 1
        r = assess(days[target], days[:target])
        out.append({
            "name": name,
            "history": [d.to_dict() for d in days[:target]],
            "today": days[target].to_dict(),
            "expected": r.to_dict(),
        })
    return out


def main() -> None:
    path = Path(sys.argv[1] if len(sys.argv) > 1 else "fixtures.json")
    path.write_text(json.dumps(build(), ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Casos exportados para {path}")


if __name__ == "__main__":
    main()
