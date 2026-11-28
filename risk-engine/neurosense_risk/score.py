"""Cálculo do risco do dia (semáforo explicável)."""

from __future__ import annotations

import math
from datetime import timedelta
from typing import Iterable

from . import config
from .baseline import compute_baseline
from .models import DailySummary, RiskAssessment


def _fmt(x: float, decimals: int) -> str:
    """Número no formato brasileiro (vírgula decimal)."""
    if decimals == 0:
        return f"{round(x):d}"
    s = f"{x:.{decimals}f}"
    if float(s) == 0:
        s = s.lstrip("-")
    return s.replace(".", ",")


def _clip(x: float, lo: float, hi: float) -> float:
    return max(lo, min(hi, x))


def level_from_score(score: int) -> str:
    if score >= config.LEVEL_HIGH_FROM:
        return "alto"
    if score >= config.LEVEL_MODERATE_FROM:
        return "moderado"
    return "baixo"


def _raise_to(level: str, minimum: str) -> str:
    order = config.LEVELS
    return level if order.index(level) >= order.index(minimum) else minimum


def assess(today: DailySummary, history: Iterable[DailySummary]) -> RiskAssessment:
    """Avalia o risco do dia `today` usando o histórico anterior a ele.

    `history` pode conter qualquer quantidade de dias; só os 28 anteriores a
    `today.date` entram na linha de base. Uma crise registrada no dia anterior
    (`crisis_reported=True`) ativa a regra de segurança.
    """
    history = list(history)
    stats, days = compute_baseline(history, today.date)

    contributions: dict[str, float] = {}
    phrases: dict[str, str] = {}
    available_weight = 0.0

    for name, spec in config.SIGNALS.items():
        value = today.get(name)
        if value is None:
            continue
        available_weight += spec.weight
        st = stats[name]
        z = (value - st.center) / st.scale
        if spec.direction == "low":
            z = -z
        z_bad = _clip(z - config.Z_DEADBAND, 0.0, config.Z_CAP)
        contributions[name] = round(spec.weight * z_bad, 3)
        phrases[name] = spec.reason.format(
            v=_fmt(value, spec.decimals), c=_fmt(st.center, spec.decimals)
        )

    if today.meds_taken_ratio is not None:
        available_weight += config.MEDS_WEIGHT
        ratio = _clip(today.meds_taken_ratio, 0.0, 1.0)
        z_bad = _clip(3.0 * (1.0 - ratio), 0.0, config.Z_CAP)
        contributions["meds"] = round(config.MEDS_WEIGHT * z_bad, 3)
        phrases["meds"] = config.MEDS_REASON.format(p=round(ratio * 100))

    load = sum(contributions.values())
    score = int(round(100 * (1 - math.exp(-load / config.SCORE_K))))
    level = level_from_score(score)

    overrides: list[str] = []
    yesterday = today.date - timedelta(days=1)
    crisis_recent = today.crisis_reported or any(
        d.crisis_reported and d.date == yesterday for d in history
    )
    if crisis_recent:
        overrides.append("crise_recente")
        level = _raise_to(level, "moderado")
    if (today.sleep_hours is not None and today.sleep_hours < 5
            and today.meds_taken_ratio is not None and today.meds_taken_ratio < 0.5):
        overrides.append("sono_curto_e_remedio")
        level = _raise_to(level, "moderado")
    if today.anxiety_self is not None and today.anxiety_self >= 5:
        overrides.append("ansiedade_maxima")
        level = _raise_to(level, "moderado")

    coverage = round(available_weight / config.TOTAL_WEIGHT, 3)
    learning = days < config.MIN_BASELINE_DAYS
    if learning or coverage < config.CONFIDENCE_MEDIUM_FROM:
        confidence = "baixa"
    elif coverage < config.CONFIDENCE_HIGH_FROM:
        confidence = "media"
    else:
        confidence = "alta"

    ranked = sorted(
        (k for k, v in contributions.items() if v > config.REASON_MIN_CONTRIBUTION),
        key=lambda k: contributions[k],
        reverse=True,
    )
    reasons = [phrases[k] for k in ranked[: config.MAX_REASONS]]
    if crisis_recent:
        reasons.insert(0, "Houve uma crise registrada nas últimas 24 horas.")
        reasons = reasons[: config.MAX_REASONS]

    return RiskAssessment(
        date=today.date,
        score=score,
        level=level,
        confidence=confidence,
        coverage=coverage,
        learning=learning,
        days_of_history=days,
        reasons=reasons,
        contributions=contributions,
        overrides=overrides,
        model_version=config.MODEL_VERSION,
    )
