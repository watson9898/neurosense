"""Estruturas de dados do motor de risco."""

from __future__ import annotations

from dataclasses import asdict, dataclass, field
from datetime import date
from typing import Optional


@dataclass
class DailySummary:
    """Resumo de um dia. Campos ausentes ficam como None.

    Convenção: o resumo do dia D traz o sono da noite que terminou em D,
    e passos, tempo de tela e remédio do dia D-1.
    """

    date: date
    sleep_hours: Optional[float] = None
    sleep_quality_self: Optional[float] = None
    resting_hr: Optional[float] = None
    hrv_rmssd: Optional[float] = None
    eda_level: Optional[float] = None
    skin_temp_delta: Optional[float] = None
    steps: Optional[float] = None
    screen_time_night_min: Optional[float] = None
    mood: Optional[float] = None
    anxiety_self: Optional[float] = None
    meds_taken_ratio: Optional[float] = None
    crisis_reported: bool = False

    def get(self, name: str) -> Optional[float]:
        return getattr(self, name)

    def to_dict(self) -> dict:
        d = asdict(self)
        d["date"] = self.date.isoformat()
        return d

    @classmethod
    def from_dict(cls, d: dict) -> "DailySummary":
        d = dict(d)
        d["date"] = date.fromisoformat(d["date"])
        return cls(**d)


@dataclass
class BaselineStat:
    center: float
    scale: float
    n: int
    personal: bool  # False = linha de base populacional (fallback)


@dataclass
class RiskAssessment:
    date: date
    score: int
    level: str
    confidence: str
    coverage: float
    learning: bool
    days_of_history: int
    reasons: list[str] = field(default_factory=list)
    contributions: dict[str, float] = field(default_factory=dict)
    overrides: list[str] = field(default_factory=list)
    model_version: str = ""

    def to_dict(self) -> dict:
        d = asdict(self)
        d["date"] = self.date.isoformat()
        return d
