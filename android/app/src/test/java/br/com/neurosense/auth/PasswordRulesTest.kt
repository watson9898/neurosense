package br.com.neurosense.auth

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordRulesTest {
    @Test fun emailValido() {
        assertNull(PasswordRules.emailError("  Pessoa.Nome+teste@Email.com.br "))
        assertNull(PasswordRules.emailError("a@b.co"))
    }

    @Test fun emailInvalido() {
        listOf("", "   ", "semarroba", "a@b", "a@@b.com", "a b@c.com", "@c.com", "a@.com").forEach {
            assertNotNull("deveria recusar '$it'", PasswordRules.emailError(it))
        }
    }

    @Test fun emailNormalizado() {
        assertEquals("pessoa@email.com", PasswordRules.normalizeEmail("  Pessoa@Email.COM "))
    }

    @Test fun senhaSimplesServe() {
        assertNull(PasswordRules.passwordError("1234"))
        assertNull(PasswordRules.passwordError("cafe"))
        assertNull(PasswordRules.passwordError("Minha senha forte 2026"))
    }

    @Test fun senhaRecusada() {
        assertNotNull(PasswordRules.passwordError(""))
        assertNotNull(PasswordRules.passwordError("123"))           // curta
        assertNotNull(PasswordRules.passwordError("a1".repeat(70))) // longa demais
    }

    @Test fun hashDeterministicoComMesmoSal() {
        val salt = ByteArray(16) { it.toByte() }
        // poucas iterações: o teste não precisa do custo real
        val a = PasswordRules.hash("cafe1234", salt, 1000)
        val b = PasswordRules.hash("cafe1234", salt, 1000)
        assertArrayEquals(a, b)
        assertEquals(32, a.size)
    }

    @Test fun hashMudaComSalOuSenha() {
        val s1 = ByteArray(16) { 1 }
        val s2 = ByteArray(16) { 2 }
        val base = PasswordRules.hash("cafe1234", s1, 1000)
        assertFalse(base.contentEquals(PasswordRules.hash("cafe1234", s2, 1000)))
        assertFalse(base.contentEquals(PasswordRules.hash("cafe1235", s1, 1000)))
    }

    @Test fun conferenciaDaSenha() {
        val salt = PasswordRules.newSalt()
        val h = PasswordRules.hash("cafe1234", salt, 1000)
        assertTrue(PasswordRules.matches("cafe1234", salt, h, 1000))
        assertFalse(PasswordRules.matches("Cafe1234", salt, h, 1000))
    }

    @Test fun saisNaoRepetem() {
        assertFalse(PasswordRules.newSalt().contentEquals(PasswordRules.newSalt()))
    }

    @Test fun bloqueioPorTentativas() {
        assertEquals(0L, PasswordRules.lockSeconds(0))
        assertEquals(0L, PasswordRules.lockSeconds(4))
        assertEquals(30L, PasswordRules.lockSeconds(5))
        assertEquals(60L, PasswordRules.lockSeconds(6))
        assertEquals(120L, PasswordRules.lockSeconds(7))
        assertEquals(900L, PasswordRules.lockSeconds(50)) // teto de 15 minutos
    }
}
