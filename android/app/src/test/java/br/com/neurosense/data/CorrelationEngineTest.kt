package br.com.neurosense.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class CorrelationEngineTest {
    private val zone: ZoneId = ZoneOffset.UTC
    private val start = LocalDate.of(2026, 10, 1)
    private val days = 30L
    private val fromMs = at(0, 0)
    private val toMs = at(days, 0) - 1

    private fun at(day: Long, hour: Int, minute: Int = 0) =
        start.plusDays(day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun episode(day: Long, hour: Int, vararg symptoms: String = arrayOf("Déjà vu")) = Episode(
        id = at(day, hour), startedAt = at(day, hour), symptoms = symptoms.toList(), intensity = 3, medsTakenToday = null, note = "",
    )

    private fun entry(day: Long, hour: Int, kind: EntryKind, label: String) =
        ContextEntry(at(day, hour) + kind.ordinal, at(day, hour), kind, label)

    private fun input(
        episodes: List<Episode>,
        entries: List<ContextEntry> = emptyList(),
        hourlyStress: Map<Long, Double> = emptyMap(),
        sleep: Map<LocalDate, Double> = emptyMap(),
        medDays: Set<LocalDate> = emptySet(),
        missed: Set<LocalDate> = emptySet(),
    ) = CorrelationInput(fromMs, toMs, episodes, entries, hourlyStress, sleep, medDays, missed, zone)

    @Test fun binomialConfere() {
        assertEquals(1.0, CorrelationEngine.binomialUpper(0, 5, 0.3), 1e-9)
        assertEquals(0.5, CorrelationEngine.binomialUpper(1, 1, 0.5), 1e-9)
        assertEquals(0.03125, CorrelationEngine.binomialUpper(5, 5, 0.5), 1e-9)
        // P(X>=2 | n=4, p=0.25) = 1 - 0.75^4 - 4*0.25*0.75^3
        assertEquals(1 - 0.31640625 - 0.421875, CorrelationEngine.binomialUpper(2, 4, 0.25), 1e-9)
        assertEquals(0.31640625, CorrelationEngine.binomialLower(0, 4, 0.25), 1e-9)
    }

    @Test fun poucosEpisodiosNaoGeraHipotese() {
        val out = CorrelationEngine.analyze(input(listOf(episode(1, 10), episode(2, 10))))
        assertTrue(out.isEmpty())
    }

    @Test fun cafeAntesDosEpisodiosViraPadraoProvavel() {
        // café às 8h a cada 3 dias; todo dia tem refeição leve ao meio-dia (controle)
        val entries = (0 until days).flatMap { d ->
            listOfNotNull(
                if (d % 3 == 0L) entry(d, 8, EntryKind.FOOD, "Café") else null,
                entry(d, 12, EntryKind.FOOD, "Refeição leve"),
            )
        }
        val episodes = listOf(0L, 6L, 12L, 21L).map { episode(it, 10) }
        val out = CorrelationEngine.analyze(input(episodes, entries))
        val coffee = out.first { it.label == "Café" }
        assertEquals(Evidence.STRONG, coffee.evidence)
        assertEquals(Direction.MORE, coffee.direction)
        assertEquals(4, coffee.episodesExposed)
        assertEquals(10, coffee.occasions)
        assertTrue(coffee.ratio > 5)
        // a refeição do meio-dia vem DEPOIS dos episódios das 10h: não pode aparecer como gatilho
        val meal = out.first { it.label == "Refeição leve" }
        assertEquals(Direction.FEWER, meal.direction)
        // o primeiro da lista é sempre o de maior evidência
        assertEquals(Evidence.STRONG, out.first().evidence)
    }

    @Test fun fatorSemRelacaoFicaFraco() {
        val entries = (0 until days).map { entry(it, 8, EntryKind.FOOD, "Água") }
        // episódios espalhados: 1 de 4 cai na janela de 6 h da água (25% do tempo)
        val episodes = listOf(episode(2, 9), episode(9, 16), episode(15, 22), episode(24, 3))
        val water = CorrelationEngine.analyze(input(episodes, entries)).first { it.label == "Água" }
        assertEquals(Evidence.WEAK, water.evidence)
    }

    @Test fun filtraPorSintoma() {
        val episodes = listOf(episode(1, 10), episode(2, 10), episode(3, 10), episode(4, 20, "Tontura"))
        assertTrue(CorrelationEngine.analyze(input(episodes), "Tontura").isEmpty())
        val morning = CorrelationEngine.analyze(input(episodes), "Déjà vu").first { it.label == CorrelationEngine.TIME_BUCKETS[1] }
        assertEquals(3, morning.episodesExposed)
        assertEquals(Evidence.STRONG, morning.evidence)
    }

    @Test fun lugarValeAteOProximoLugar() {
        val entries = (0 until days).flatMap { d ->
            listOf(entry(d, 8, EntryKind.PLACE, "Trabalho"), entry(d, 18, EntryKind.PLACE, "Casa"))
        }
        val episodes = listOf(3L, 8L, 14L, 20L).map { episode(it, 15) }
        val out = CorrelationEngine.analyze(input(episodes, entries))
        val work = out.first { it.label == "Trabalho" }
        assertEquals(FactorKind.PLACE, work.kind)
        assertEquals(4, work.episodesExposed)
        assertEquals(Direction.MORE, work.direction)
        assertEquals(0, out.first { it.label == "Casa" }.episodesExposed)
    }

    @Test fun sonoCurtoETensaoAlta() {
        val shortNights = setOf(4L, 11L, 18L, 25L)
        val sleep = (0 until days).associate { start.plusDays(it) to if (it in shortNights) 4.5 else 7.5 }
        val episodes = shortNights.map { episode(it, 14) }
        // tensão alta só na hora anterior a cada episódio
        val hourly = (fromMs / 3_600_000..toMs / 3_600_000).associateWith { h ->
            if (episodes.any { it.startedAt / 3_600_000 == h + 1 }) 75.0 else 20.0
        }
        val out = CorrelationEngine.analyze(input(episodes, hourlyStress = hourly, sleep = sleep))
        assertEquals(Evidence.STRONG, out.first { it.kind == FactorKind.SLEEP }.evidence)
        val stress = out.first { it.kind == FactorKind.STRESS }
        assertEquals(4, stress.episodesExposed)
        assertEquals(Evidence.STRONG, stress.evidence)
    }

    @Test fun reacaoDoCorpoAoAlimento() {
        // tensão 20 o dia todo; nas 2 h depois de cada café sobe para 45
        val coffeeDays = listOf(1L, 2L, 3L)
        val points = (0 until 5L).flatMap { d ->
            (0 until 1440).map { m ->
                val after = d in coffeeDays && m in 480 until 600
                MinutePoint(at(d, 0) / 60_000 + m, if (after) 85.0 else 65.0, if (after) 45.0 else 20.0)
            }
        }
        val entries = coffeeDays.map { entry(it, 8, EntryKind.FOOD, "Café") } + entry(1, 15, EntryKind.FOOD, "Fruta")
        val effects = CorrelationEngine.foodEffects(entries, Series(points))
        assertEquals(1, effects.size) // fruta só tem 1 registro: não dá para dizer nada
        assertEquals("Café", effects[0].label)
        assertEquals(3, effects[0].n)
        assertEquals(25.0, effects[0].delta, 0.5)
    }

    @Test fun assinaturaAntesDosEpisodios() {
        val episodes = listOf(1L, 2L, 3L).map { episode(it, 10) }
        val points = (0 until 5L).flatMap { d ->
            (0 until 1440).map { m ->
                val pre = d in 1L..3L && m in 570 until 600
                MinutePoint(at(d, 0) / 60_000 + m, if (pre) 95.0 else 65.0, if (pre) 70.0 else 20.0)
            }
        }
        val series = Series(points)
        val sig = CorrelationEngine.signature(episodes, series)
        assertNotNull(sig)
        assertEquals(3, sig!!.n)
        assertEquals(70.0, sig.preStress, 0.1)
        assertTrue(sig.usualStress < 22)
        assertTrue(CorrelationEngine.resembles(60.0, sig))
        assertTrue(!CorrelationEngine.resembles(30.0, sig))
        assertNull(CorrelationEngine.signature(episodes.take(2), series))
    }

    @Test fun seriePorHoraEDia() {
        val points = (0 until 120).map { MinutePoint(at(0, 9) / 60_000 + it, 70.0, if (it < 60) 30.0 else 50.0) }
        val s = Series(points)
        assertEquals(30.0, s.hourlyStress()[at(0, 9) / 3_600_000]!!, 1e-9)
        assertEquals(50.0, s.hourlyStress()[at(0, 10) / 3_600_000]!!, 1e-9)
        assertEquals(40.0, s.daily(zone) { it.stress }[start]!!, 1e-9)
        assertEquals(30.0, s.mean(at(0, 9), at(0, 10)) { it.stress }!!, 1e-9)
        assertNull(s.mean(at(0, 12), at(0, 13)) { it.stress })
    }
}
