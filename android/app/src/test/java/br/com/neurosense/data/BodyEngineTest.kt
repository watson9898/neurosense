package br.com.neurosense.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BodyEngineTest {
    private val now = 1_000_000_000L
    private val base = Baseline(rest = 60.0, span = 40.0, learned = true)

    /** Um ponto por segundo nos últimos [seconds] s, com batimento dado por [hr](segundos atrás). */
    private fun window(seconds: Int = 330, motion: Int? = 2, hr: (Int) -> Int) =
        (0..seconds).map { ago -> LivePoint(now - ago * 1000L, hr(ago), motion) }

    @Test fun semLeituraNaoInventaEstado() {
        assertEquals(BodyLevel.NO_DATA, BodyEngine.evaluate(emptyList(), now, base).level)
        // leitura velha (2 min) também não vale
        assertEquals(BodyLevel.NO_DATA, BodyEngine.evaluate(listOf(LivePoint(now - 120_000, 70)), now, base).level)
    }

    @Test fun pertoDoRepousoCalmo() {
        val s = BodyEngine.evaluate(window { 62 }, now, base)
        assertEquals(BodyLevel.CALM, s.level)
        assertEquals(2, s.restDelta)
    }

    @Test fun batimentoAltoParadoMuitoAtivado() {
        val s = BodyEngine.evaluate(window { 96 }, now, base)
        assertEquals(BodyLevel.HIGH, s.level)
        assertEquals(90, s.stress)
    }

    @Test fun batimentoAltoEmMovimentoNaoContaComoTensao() {
        val s = BodyEngine.evaluate(window(motion = 70) { 96 }, now, base)
        assertEquals(BodyLevel.MOVING, s.level)
        assertEquals(90, s.activation)
        assertTrue(s.stress < 20)
    }

    @Test fun subidaRapidaParadoSomaTensao() {
        val steady = BodyEngine.evaluate(window { 80 }, now, base)
        val rising = BodyEngine.evaluate(window { ago -> if (ago < 60) 80 else 60 }, now, base)
        assertEquals(20, rising.trend)
        assertEquals(steady.stress + BodyConfig.RAPID_RISE_BONUS, rising.stress)
        assertTrue(rising.reasons.any { it.startsWith("Subida rápida") })
    }

    @Test fun hrvAbaixoDoHabitualSomaTensao() {
        val b = base.copy(rmssd = 50.0)
        val normal = BodyEngine.evaluate(listOf(LivePoint(now, 80, 2, 48)), now, b)
        val low = BodyEngine.evaluate(listOf(LivePoint(now, 80, 2, 30)), now, b)
        assertEquals(normal.stress + BodyConfig.HRV_BONUS, low.stress)
    }

    @Test fun linhaDeBaseAprendeComDuasHoras() {
        val minutes = (0 until 200).map { 58.0 + it % 40 }
        val b = BodyEngine.baseline(minutes)
        assertTrue(b.learned)
        assertTrue(b.rest in 58.0..64.0)
        assertTrue(b.span in BodyConfig.MIN_SPAN..BodyConfig.MAX_SPAN)
    }

    @Test fun linhaDeBaseProvisoriaComPoucosDados() {
        assertFalse(BodyEngine.baseline(listOf(70.0, 71.0, 72.0, 70.0, 69.0, 73.0)).learned)
        assertFalse(BodyEngine.baseline(emptyList()).learned)
        // sem histórico próprio, o repouso do Health Connect serve de referência
        val hc = BodyEngine.baseline(emptyList(), hcResting = 57.0)
        assertTrue(hc.learned)
        assertEquals(57.0, hc.rest, 0.0)
    }
}
