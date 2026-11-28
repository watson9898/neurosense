"""Motor de risco do NeuroSense AI.

Uso básico:

    from neurosense_risk import DailySummary, assess
    result = assess(today, history)
    print(result.level, result.score, result.reasons)

"""

from .models import DailySummary, RiskAssessment
from .baseline import compute_baseline
from .score import assess

__all__ = ["DailySummary", "RiskAssessment", "compute_baseline", "assess"]
__version__ = "1.0.0"
