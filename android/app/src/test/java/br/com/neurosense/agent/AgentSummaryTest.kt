package br.com.neurosense.agent

import br.com.neurosense.data.AlertLog
import br.com.neurosense.data.ContextEntry
import br.com.neurosense.data.EntryKind
import br.com.neurosense.data.Episode
import br.com.neurosense.data.Profile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class AgentSummaryTest {
    private val now = 1_800_000_000_000L
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val profile = Profile(
        name = "Fulano Exemplo", birthYear = 1995, weightKg = 72.0, heightCm = 176.0,
        diet = "pouco açúcar", wake = "07:00", usualDay = "ônibus cheio de manhã",
    )

    private fun build(episodes: List<Episode> = emptyList(), entries: List<ContextEntry> = emptyList(), memory: String = "") =
        AgentSummary.build(now, zone, 2026, profile, episodes, entries, listOf(AlertLog(now - 1000, listOf("suor"), falseAlarm = true)),
            emptyList(), null, emptyList(), listOf("Remédio X"), 2, 62, memory)

    @Test fun `nunca inclui o nome da pessoa`() {
        val text = build()
        assertFalse(text.contains("Fulano"))
        assertFalse(text.contains("Exemplo"))
    }

    @Test fun `inclui idade imc rotina e remedios`() {
        val text = build()
        assertTrue(text.contains("Idade: 31 anos"))
        assertTrue(text.contains("IMC: 23,2"))
        assertTrue(text.contains("Acordar: 07:00"))
        assertTrue(text.contains("pouco açúcar"))
        assertTrue(text.contains("Remédio X"))
        assertTrue(text.contains("alarme falso: 1"))
    }

    @Test fun `episodio leva sintomas sinais e o que veio antes`() {
        val ep = Episode(1, now - 3_600_000, listOf("Déjà vu", "Suor frio"), 4, true, "no ônibus", hr = 104, stress = 71,
            place = "Transporte", signs = listOf("suor", "tremor"))
        val coffee = ContextEntry(1, now - 2 * 3_600_000, EntryKind.FOOD, "Café")
        val text = build(listOf(ep), listOf(coffee))
        assertTrue(text.contains("Déjà vu, Suor frio; intensidade 4/5; 104 bpm; tensão 71/100"))
        assertTrue(text.contains("sinais no relógio: suor, tremor"))
        assertTrue(text.contains("nas 6 h antes: Café"))
        assertTrue(text.contains("Comida/bebida: Café ×1"))
    }

    @Test fun `episodio antigo fica de fora`() {
        val old = Episode(2, now - 90L * 86_400_000L, listOf("Tontura"), 2, null, "")
        assertTrue(build(listOf(old)).contains("Nenhum registrado."))
    }

    @Test fun `conclusao anterior entra como memoria`() {
        assertTrue(build(memory = "Café pela manhã aparece antes de vários episódios.").contains("Conclusões da análise anterior"))
        assertFalse(build().contains("Conclusões da análise anterior"))
    }
}
