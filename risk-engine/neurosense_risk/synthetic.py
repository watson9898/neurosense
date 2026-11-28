"""Gerador de dados sintéticos para testes e demonstrações.

Nenhum dado aqui é real. Os valores imitam uma pessoa com rotina estável
e alguns dias de estresse, para exercitar o motor de risco.
"""

from __future__ import annotations

import random
from datetime import date, timedelta

from .models import DailySummary

SENSOR_SETS = {
    "phone": {"sleep_hours", "steps", "screen_time_night_min"},
    "watch": {"sleep_hours", "steps", "resting_hr", "hrv_rmssd"},
    "neuroband": {"sleep_hours", "steps", "resting_hr", "hrv_rmssd", "eda_level", "skin_temp_delta"},
}
CHECKIN = {"mood", "anxiety_self", "sleep_quality_self"}


def normal_day(d: date, rng: random.Random) -> dict:
    return {
        "date": d,
        "sleep_hours": rng.gauss(7.2, 0.4),
        "sleep_quality_self": rng.choice([3, 4, 4, 4, 5]),
        "resting_hr": rng.gauss(62, 2),
        "hrv_rmssd": rng.gauss(45, 4),
        "eda_level": rng.gauss(2.5, 0.3),
        "skin_temp_delta": rng.gauss(0.0, 0.1),
        "steps": rng.gauss(7500, 900),
        "screen_time_night_min": max(0.0, rng.gauss(20, 8)),
        "mood": rng.choice([3, 4, 4, 4, 5]),
        "anxiety_self": rng.choice([1, 2, 2, 2, 3]),
        "meds_taken_ratio": rng.choice([1.0, 1.0, 1.0, 1.0, 0.5]),
    }


def stressed_day(d: date, rng: random.Random, intensity: float = 1.0) -> dict:
    x = normal_day(d, rng)
    x.update({
        "sleep_hours": 7.2 - 2.4 * intensity + rng.gauss(0, 0.2),
        "sleep_quality_self": 2 if intensity > 0.6 else 3,
        "resting_hr": 62 + 9 * intensity,
        "hrv_rmssd": 45 - 18 * intensity,
        "eda_level": 2.5 + 2.0 * intensity,
        "steps": 7500 - 3000 * intensity,
        "screen_time_night_min": 20 + 60 * intensity,
        "mood": 2 if intensity > 0.6 else 3,
        "anxiety_self": 4 if intensity > 0.6 else 3,
        "meds_taken_ratio": 0.5 if intensity > 0.6 else 1.0,
    })
    return x


def generate(days: int = 42, start: date | None = None, sensors: str = "neuroband",
             checkin: bool = True, stress_days: dict[int, float] | None = None,
             seed: int = 7) -> list[DailySummary]:
    """Gera `days` resumos diários.

    sensors: "phone", "watch" ou "neuroband" (define quais campos existem).
    stress_days: {índice do dia: intensidade 0..1}.
    """
    rng = random.Random(seed)
    start = start or date(2026, 10, 1)
    stress_days = stress_days or {}
    keep = SENSOR_SETS[sensors] | (CHECKIN if checkin else set()) | {"meds_taken_ratio", "date"}
    out = []
    for i in range(days):
        d = start + timedelta(days=i)
        raw = stressed_day(d, rng, stress_days[i]) if i in stress_days else normal_day(d, rng)
        fields = {k: (round(v, 2) if isinstance(v, float) else v) for k, v in raw.items() if k in keep}
        out.append(DailySummary(**fields))
    return out
