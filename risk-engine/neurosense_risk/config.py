"""Constantes do modelo de risco (fonte única).

Ao mudar qualquer valor, atualize os testes.
"""

from dataclasses import dataclass

MODEL_VERSION = "rules-1.0"

BASELINE_WINDOW_DAYS = 28
MIN_BASELINE_DAYS = 14
Z_CAP = 3.0
Z_DEADBAND = 1.0  # desvios de até 1 escala contam como normal
SCORE_K = 4.0  # pontuação = 100 * (1 - exp(-carga / SCORE_K))

LEVEL_MODERATE_FROM = 40
LEVEL_HIGH_FROM = 65

REASON_MIN_CONTRIBUTION = 0.3
MAX_REASONS = 3

CONFIDENCE_MEDIUM_FROM = 0.35
CONFIDENCE_HIGH_FROM = 0.70

MEDS_WEIGHT = 1.2

LEVELS = ("baixo", "moderado", "alto")


@dataclass(frozen=True)
class SignalSpec:
    direction: str  # "low" = valor baixo é ruim; "high" = valor alto é ruim
    weight: float
    min_scale: float
    pop_center: float
    pop_scale: float
    reason: str  # modelo de frase; {v} = valor do dia, {c} = normal da pessoa
    decimals: int = 1


SIGNALS: dict[str, SignalSpec] = {
    "sleep_hours": SignalSpec("low", 1.2, 0.5, 7.0, 1.0,
                              "Você dormiu {v} h (seu normal: {c} h)."),
    "hrv_rmssd": SignalSpec("low", 1.2, 5.0, 40.0, 12.0,
                            "Variabilidade cardíaca {v} ms (seu normal: {c} ms).", 0),
    "resting_hr": SignalSpec("high", 1.0, 3.0, 68.0, 7.0,
                             "Coração em repouso {v} bpm (seu normal: {c} bpm).", 0),
    "eda_level": SignalSpec("high", 1.0, 0.5, 3.0, 1.5,
                            "Condutância da pele {v} µS (seu normal: {c} µS), sinal de estresse."),
    "anxiety_self": SignalSpec("high", 1.0, 1.0, 2.5, 1.0,
                               "Você marcou ansiedade {v} de 5 no check-in.", 0),
    "mood": SignalSpec("low", 0.8, 1.0, 3.5, 1.0,
                       "Você marcou humor {v} de 5 no check-in.", 0),
    "sleep_quality_self": SignalSpec("low", 0.6, 1.0, 3.5, 1.0,
                                     "Você avaliou seu sono com {v} de 5.", 0),
    "screen_time_night_min": SignalSpec("high", 0.4, 15.0, 30.0, 25.0,
                                        "{v} min de celular durante a noite (seu normal: {c} min).", 0),
    "skin_temp_delta": SignalSpec("high", 0.3, 0.2, 0.0, 0.4,
                                  "Temperatura da pele {v} °C (seu normal: {c} °C)."),
    "steps": SignalSpec("low", 0.3, 1000.0, 6000.0, 2500.0,
                        "{v} passos ontem (seu normal: {c}).", 0),
}

MEDS_REASON = "Remédio de ontem: {p}% das doses tomadas."

TOTAL_WEIGHT = sum(s.weight for s in SIGNALS.values()) + MEDS_WEIGHT
