package br.com.neurosense.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileEngineTest {
    @Test fun `imc usa peso e altura em metros`() {
        assertEquals(22.86, ProfileEngine.bmi(Profile(weightKg = 70.0, heightCm = 175.0))!!, 0.01)
    }

    @Test fun `sem peso ou altura nao ha imc`() {
        assertNull(ProfileEngine.bmi(Profile(weightKg = 70.0)))
        assertNull(ProfileEngine.bmi(Profile(heightCm = 175.0)))
        assertNull(ProfileEngine.bmi(Profile(weightKg = 70.0, heightCm = 17.0)))
    }

    @Test fun `faixas da oms`() {
        assertEquals("abaixo do peso", ProfileEngine.bmiLabel(18.4))
        assertEquals("peso normal", ProfileEngine.bmiLabel(18.5))
        assertEquals("sobrepeso", ProfileEngine.bmiLabel(25.0))
        assertEquals("obesidade", ProfileEngine.bmiLabel(30.0))
    }

    @Test fun `idade vem do ano de nascimento`() {
        assertEquals(28, ProfileEngine.age(Profile(birthYear = 1998), 2026))
        assertNull(ProfileEngine.age(Profile(), 2026))
        assertNull(ProfileEngine.age(Profile(birthYear = 2030), 2026))
    }
}
