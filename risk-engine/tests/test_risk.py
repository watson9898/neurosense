from datetime import date, timedelta

import pytest

from neurosense_risk import DailySummary, assess, compute_baseline
from neurosense_risk import config
from neurosense_risk.baseline import robust_stat
from neurosense_risk.synthetic import generate


def history(n=28, **kw):
    return generate(days=n, **kw)


def next_day(hist, **fields):
    return DailySummary(date=hist[-1].date + timedelta(days=1), **fields)


# ---------- linha de base ----------

def test_robust_stat_ignora_outlier():
    c, s = robust_stat([7.0, 7.1, 6.9, 7.2, 7.0, 2.0], min_scale=0.5)
    assert 6.9 <= c <= 7.1
    assert s == pytest.approx(0.5)  # MAD pequeno, vale o piso


def test_baseline_pessoal_depois_de_14_dias():
    h = history(20)
    stats, days = compute_baseline(h, h[-1].date + timedelta(days=1))
    assert days == 20
    assert stats["sleep_hours"].personal
    assert 6.8 < stats["sleep_hours"].center < 7.6


def test_baseline_populacional_antes_de_14_dias():
    h = history(5)
    stats, days = compute_baseline(h, h[-1].date + timedelta(days=1))
    assert days == 5
    assert not stats["hrv_rmssd"].personal
    assert stats["hrv_rmssd"].center == config.SIGNALS["hrv_rmssd"].pop_center


def test_baseline_usa_so_janela_de_28_dias():
    h = history(60)
    stats, days = compute_baseline(h, h[-1].date + timedelta(days=1))
    assert days == config.BASELINE_WINDOW_DAYS


# ---------- pontuação ----------

def test_dia_normal_fica_verde():
    h = history(28)
    today = next_day(h, sleep_hours=7.2, resting_hr=62, hrv_rmssd=45, eda_level=2.5,
                     skin_temp_delta=0.0, steps=7500, mood=4, anxiety_self=2,
                     sleep_quality_self=4, meds_taken_ratio=1.0)
    r = assess(today, h)
    assert r.level == "baixo"
    assert r.score < config.LEVEL_MODERATE_FROM
    assert r.confidence == "alta"


def test_dia_ruim_fica_vermelho_com_motivos():
    h = history(28)
    today = next_day(h, sleep_hours=4.6, resting_hr=72, hrv_rmssd=24, eda_level=4.8,
                     skin_temp_delta=0.3, steps=4000, mood=2, anxiety_self=4,
                     sleep_quality_self=2, meds_taken_ratio=0.5)
    r = assess(today, h)
    assert r.level == "alto"
    assert r.score >= config.LEVEL_HIGH_FROM
    assert 1 <= len(r.reasons) <= config.MAX_REASONS
    assert all(isinstance(m, str) and m.endswith(".") for m in r.reasons)


def test_motivos_ordenados_pela_contribuicao():
    h = history(28)
    today = next_day(h, sleep_hours=3.5, hrv_rmssd=40, resting_hr=63)
    r = assess(today, h)
    assert r.reasons[0].startswith("Você dormiu 3,5 h")


def test_pontuacao_sobe_quando_o_sono_piora():
    h = history(28)
    scores = [assess(next_day(h, sleep_hours=s), h).score for s in (7.2, 6.0, 5.0, 4.0)]
    assert scores == sorted(scores)
    assert scores[-1] > scores[0]


def test_pontuacao_fica_entre_0_e_100():
    h = history(28)
    extremo = next_day(h, sleep_hours=0, resting_hr=200, hrv_rmssd=1, eda_level=50,
                       skin_temp_delta=5, steps=0, mood=1, anxiety_self=5,
                       sleep_quality_self=1, screen_time_night_min=600, meds_taken_ratio=0)
    r = assess(extremo, h)
    assert 0 <= r.score <= 100


def test_valores_melhores_que_o_normal_nao_aumentam_risco():
    h = history(28)
    r = assess(next_day(h, sleep_hours=9.0, hrv_rmssd=70, resting_hr=55), h)
    assert r.score == 0


# ---------- regras de segurança ----------

def test_crise_ontem_eleva_para_moderado():
    h = history(28)
    h[-1].crisis_reported = True
    r = assess(next_day(h, sleep_hours=7.2), h)
    assert r.level == "moderado"
    assert "crise_recente" in r.overrides
    assert r.reasons[0].startswith("Houve uma crise")


def test_sono_curto_e_remedio_esquecido_eleva_para_moderado():
    h = history(28, sensors="phone", checkin=False)
    r = assess(next_day(h, sleep_hours=4.9, meds_taken_ratio=0.0), h)
    assert r.level in ("moderado", "alto")
    assert "sono_curto_e_remedio" in r.overrides


def test_ansiedade_5_eleva_para_moderado():
    h = history(28)
    r = assess(next_day(h, anxiety_self=5), h)
    assert r.level in ("moderado", "alto")
    assert "ansiedade_maxima" in r.overrides


def test_regra_nunca_rebaixa_nivel():
    h = history(28)
    h[-1].crisis_reported = True
    today = next_day(h, sleep_hours=3.0, resting_hr=80, hrv_rmssd=15, eda_level=6,
                     anxiety_self=5, mood=1, meds_taken_ratio=0)
    assert assess(today, h).level == "alto"


# ---------- confiança ----------

def test_confianca_baixa_no_periodo_de_aprendizagem():
    h = history(7)
    r = assess(next_day(h, sleep_hours=7, resting_hr=62, hrv_rmssd=45, eda_level=2.5,
                        mood=4, anxiety_self=2, meds_taken_ratio=1), h)
    assert r.learning
    assert r.confidence == "baixa"


def test_confianca_aumenta_com_mais_sensores():
    h_phone = history(28, sensors="phone", checkin=False)
    h_band = history(28, sensors="neuroband")
    so_celular = assess(next_day(h_phone, sleep_hours=7, steps=7000, screen_time_night_min=20,
                                 meds_taken_ratio=1), h_phone)
    completo = assess(next_day(h_band, sleep_hours=7, steps=7000, resting_hr=62, hrv_rmssd=45,
                               eda_level=2.5, skin_temp_delta=0, mood=4, anxiety_self=2,
                               sleep_quality_self=4, meds_taken_ratio=1), h_band)
    assert so_celular.coverage < completo.coverage
    assert so_celular.confidence == "baixa"
    assert completo.confidence == "alta"


def test_dados_ausentes_nao_quebram():
    h = history(28)
    r = assess(next_day(h), h)
    assert r.score == 0
    assert r.coverage == 0
    assert r.confidence == "baixa"


def test_saida_serializavel():
    h = history(28)
    d = assess(next_day(h, sleep_hours=5), h).to_dict()
    assert d["date"] == (h[-1].date + timedelta(days=1)).isoformat()
    assert d["model_version"] == config.MODEL_VERSION
