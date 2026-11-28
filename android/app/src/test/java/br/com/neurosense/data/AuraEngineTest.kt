package br.com.neurosense.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuraEngineTest {
    private val now = 1_800_000_000_000L
    private val base = Baseline(rest = 62.0, span = 40.0, learned = true)

    /** 10 min de leituras a cada 2 s; os últimos 30 s usam os valores "agora". */
    private fun window(
        hr: Int = 64, hrNow: Int = hr, motion: Int = 2,
        eda: Double? = 1.0, edaNow: Double? = eda,
        skin: Double? = 33.0, skinNow: Double? = skin,
        tremor: Int? = 3, tremorNow: Int? = tremor,
    ) = (0..300).map { i ->
        val ago = i * 2_000L
        val recent = ago <= 30_000
        LivePoint(
            now - ago, if (recent) hrNow else hr, motion,
            tremor = if (recent) tremorNow else tremor,
            eda = if (recent) edaNow else eda,
            skin = if (recent) skinNow else skin,
        )
    }

    private fun eval(w: List<LivePoint>) = AuraEngine.evaluate(w, BodyEngine.evaluate(w, now, base), now)

    @Test fun `tudo estavel nao acusa nada`() {
        val s = eval(window())
        assertTrue(s.active.isEmpty())
        assertFalse(s.coinciding)
        assertEquals(setOf(Sign.SWEAT, Sign.HEAT, Sign.COLD, Sign.TREMOR, Sign.TENSION), s.available)
    }

    @Test fun `um sinal sozinho nao basta`() {
        val s = eval(window(edaNow = 1.6))
        assertEquals(listOf(Sign.SWEAT), s.active)
        assertFalse(s.coinciding)
    }

    @Test fun `suor e tremor juntos coincidem`() {
        val s = eval(window(edaNow = 1.5, tremorNow = 25))
        assertEquals(listOf(Sign.SWEAT, Sign.TREMOR), s.active)
        assertTrue(s.coinciding)
        assertEquals(50, s.edaRisePct)
    }

    @Test fun `pele quente e tensao parado coincidem`() {
        val s = eval(window(hrNow = 92, skinNow = 33.6))
        assertTrue(Sign.HEAT in s.active && Sign.TENSION in s.active)
        assertTrue(s.coinciding)
    }

    @Test fun `pele esfriando conta como sinal`() {
        assertEquals(listOf(Sign.COLD), eval(window(skinNow = 32.4)).active)
    }

    @Test fun `em exercicio nao avisa`() {
        val s = eval(window(hr = 110, motion = 70, edaNow = 2.0, skinNow = 34.0, tremorNow = 40))
        assertTrue(s.moving)
        assertFalse(s.coinciding)
        assertFalse(Sign.TREMOR in s.active)
    }

    @Test fun `sem sensores de pele usa so o que existe`() {
        val s = eval(window(hrNow = 92, eda = null, skin = null, tremorNow = 30))
        assertEquals(setOf(Sign.TREMOR, Sign.TENSION), s.available)
        assertTrue(s.coinciding)
    }

    @Test fun `sem referencia ainda nao compara`() {
        val w = window(edaNow = 3.0).filter { now - it.t <= 30_000 }
        val s = eval(w)
        assertFalse(Sign.SWEAT in s.available)
        assertFalse(s.coinciding)
    }

    @Test fun `aviso exige sinais mantidos e respeita o intervalo`() {
        val t = AuraTracker()
        assertFalse(t.step(true, now))
        assertFalse(t.step(true, now + 10_000))
        assertTrue(t.step(true, now + AuraConfig.HOLD_MS))
        assertFalse(t.step(true, now + AuraConfig.HOLD_MS + 2_000))
        // sinais somem e voltam antes do intervalo: não repete
        assertFalse(t.step(false, now + 60_000))
        assertFalse(t.step(true, now + 70_000))
        assertFalse(t.step(true, now + 70_000 + AuraConfig.HOLD_MS))
        // depois do intervalo, avisa de novo
        val later = now + AuraConfig.COOLDOWN_MS + AuraConfig.HOLD_MS
        assertTrue(t.step(true, later))
    }

    @Test fun `sinal que pisca nao dispara`() {
        val t = AuraTracker()
        assertFalse(t.step(true, now))
        assertFalse(t.step(false, now + 8_000))
        assertFalse(t.step(true, now + 16_000))
        assertFalse(t.step(true, now + 24_000))
    }

    @Test fun `aviso com episodio por perto conta como confirmado`() {
        val alerts = listOf(AlertLog(now, listOf("suor")), AlertLog(now - 3_600_000, listOf("tremor")),
            AlertLog(now - 7_200_000, listOf("suor"), falseAlarm = true))
        val ep = Episode(1, now + 120_000, listOf("Déjà vu"), 3, null, "")
        val ep2 = Episode(2, now - 7_200_000, listOf("Déjà vu"), 3, null, "")
        assertEquals(1, AuraEngine.confirmed(alerts, listOf(ep, ep2)))
    }
}
