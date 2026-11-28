package br.com.neurosense.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class StabilityEngineTest {
    private val zone: ZoneId = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 11, 6)

    private fun days(recent: Double, base: Double) =
        (0L until 14L).associate { d -> today.minusDays(d) to if (d < 3) recent else base }

    private fun episodeOn(daysAgo: Long, vararg symptoms: String) = Episode(
        id = daysAgo,
        startedAt = today.minusDays(daysAgo).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(),
        symptoms = symptoms.toList(), intensity = 3, medsTakenToday = true, note = "",
    )

    @Test fun semDadosFicaAprendendo() {
        assertEquals(StabilityLevel.COLLECTING, StabilityEngine.evaluate(today, emptyMap(), emptyMap(), emptyList(), zone).level)
    }

    @Test fun batimentoNormalEstavel() {
        assertEquals(StabilityLevel.STABLE, StabilityEngine.evaluate(today, days(72.0, 70.0), emptyMap(), emptyList(), zone).level)
    }

    @Test fun batimentoAltoPedeAtencao() {
        val s = StabilityEngine.evaluate(today, days(80.0, 70.0), emptyMap(), emptyList(), zone)
        assertEquals(StabilityLevel.ATTENTION, s.level)
    }

    @Test fun convulsaoRecenteInstavel() {
        val s = StabilityEngine.evaluate(today, days(70.0, 70.0), emptyMap(), listOf(episodeOn(1, "Convulsão")), zone)
        assertEquals(StabilityLevel.UNSTABLE, s.level)
    }

    @Test fun maisEpisodiosNaSemanaPedeAtencao() {
        val eps = listOf(episodeOn(1, "Déjà vu"), episodeOn(4, "Tontura"))
        assertEquals(StabilityLevel.ATTENTION, StabilityEngine.evaluate(today, days(70.0, 70.0), emptyMap(), eps, zone).level)
    }

    @Test fun tensaoAcimaDoHabitualPedeAtencao() {
        assertEquals(StabilityLevel.ATTENTION, StabilityEngine.evaluate(today, emptyMap(), days(48.0, 30.0), emptyList(), zone).level)
    }

    @Test fun tensaoHabitualEstavel() {
        assertEquals(StabilityLevel.STABLE, StabilityEngine.evaluate(today, emptyMap(), days(33.0, 30.0), emptyList(), zone).level)
    }
}
