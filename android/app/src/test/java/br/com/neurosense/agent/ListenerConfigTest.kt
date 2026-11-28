package br.com.neurosense.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenerConfigTest {
    @Test fun `separa a resposta das anotacoes`() {
        val (reply, notes) = ListenerConfig.split("Parece que o dia foi pesado.\n${ListenerConfig.NOTES_MARK}\nTrabalha à noite. Orar a acalma.")
        assertEquals("Parece que o dia foi pesado.", reply)
        assertEquals("Trabalha à noite. Orar a acalma.", notes)
    }

    @Test fun `sem marcador tudo e resposta e as anotacoes nao mudam`() {
        val (reply, notes) = ListenerConfig.split("  Estou ouvindo.  ")
        assertEquals("Estou ouvindo.", reply)
        assertNull(notes)
    }

    @Test fun `marcador sem texto nao apaga as anotacoes`() {
        assertNull(ListenerConfig.split("Entendi.\n${ListenerConfig.NOTES_MARK}\n  ").second)
    }

    @Test fun `mensagem leva anotacoes relatos anteriores e o relato de agora`() {
        val msg = ListenerConfig.userMessage("Hoje tive um déjà vu no ônibus.", "Pega ônibus cedo.", listOf("Ontem dormi mal." to "Entendi."))
        assertTrue(msg.contains("Anotações anteriores sobre a pessoa:\nPega ônibus cedo."))
        assertTrue(msg.contains("Ela: Ontem dormi mal.\nVocê: Entendi."))
        assertTrue(msg.endsWith("Relato de agora:\nHoje tive um déjà vu no ônibus."))
        assertFalse(ListenerConfig.userMessage("Oi", "", emptyList()).contains("Anotações anteriores"))
    }
}
