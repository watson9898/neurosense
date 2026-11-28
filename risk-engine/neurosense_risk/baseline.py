"""Linha de base pessoal robusta (mediana e MAD)."""

from __future__ import annotations

from datetime import date, timedelta
from statistics import median
from typing import Iterable

from . import config
from .models import BaselineStat, DailySummary

MAD_TO_SD = 1.4826


def robust_stat(values: list[float], min_scale: float) -> tuple[float, float]:
    """Retorna (mediana, 1.4826 * MAD) com piso mínimo na escala."""
    c = median(values)
    mad = median(abs(v - c) for v in values)
    return c, max(MAD_TO_SD * mad, min_scale)


def history_window(history: Iterable[DailySummary], ref_date: date) -> list[DailySummary]:
    """Dias estritamente anteriores a ref_date, dentro da janela da linha de base."""
    start = ref_date - timedelta(days=config.BASELINE_WINDOW_DAYS)
    return [d for d in history if start <= d.date < ref_date]


def compute_baseline(history: Iterable[DailySummary], ref_date: date) -> tuple[dict[str, BaselineStat], int]:
    """Calcula a linha de base de cada sinal para o dia ref_date.

    Retorna (estatísticas por sinal, número de dias de histórico na janela).
    Sinais com menos de MIN_BASELINE_DAYS valores usam a linha de base populacional.
    """
    window = history_window(history, ref_date)
    days = len({d.date for d in window})
    stats: dict[str, BaselineStat] = {}
    for name, spec in config.SIGNALS.items():
        values = [v for v in (d.get(name) for d in window) if v is not None]
        if len(values) >= config.MIN_BASELINE_DAYS:
            c, s = robust_stat(values, spec.min_scale)
            stats[name] = BaselineStat(c, s, len(values), True)
        else:
            stats[name] = BaselineStat(spec.pop_center, max(spec.pop_scale, spec.min_scale), len(values), False)
    return stats, days
