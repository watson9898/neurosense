package br.com.neurosense.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceEngineTest {
    // 0,001 grau de latitude = cerca de 111 m
    private val home = SavedPlace("Casa", -23.5500, -46.6300)
    private val work = SavedPlace("Trabalho", -23.5600, -46.6500)
    private val places = listOf(home, work)

    @Test fun `distancia de um milesimo de grau de latitude e cerca de 111 m`() {
        val d = PlaceEngine.distanceM(-23.5500, -46.6300, -23.5510, -46.6300)
        assertTrue("d=$d", d in 110.0..112.5)
        assertEquals(0.0, PlaceEngine.distanceM(1.0, 2.0, 1.0, 2.0), 1e-6)
    }

    @Test fun `dentro do raio acha o lugar e fora nao`() {
        assertEquals(home, PlaceEngine.nearest(-23.5505, -46.6300, places))   // ~55 m
        assertNull(PlaceEngine.nearest(-23.5520, -46.6300, places))           // ~220 m
    }

    @Test fun `chegar em um lugar conhecido marca o lugar`() {
        assertEquals("Trabalho", PlaceEngine.decide(work.lat, work.lon, places, current = "Casa"))
        assertEquals("Casa", PlaceEngine.decide(home.lat, home.lon, places, current = null))
    }

    @Test fun `continuar no mesmo lugar nao marca de novo`() {
        assertNull(PlaceEngine.decide(home.lat, home.lon, places, current = "Casa"))
    }

    @Test fun `sair do lugar marcado encerra o lugar`() {
        assertEquals(PlaceConfig.AWAY_LABEL, PlaceEngine.decide(-23.5700, -46.6300, places, current = "Casa"))
        // perto demais para dizer que saiu (entre o raio e a distância de saída)
        assertNull(PlaceEngine.decide(-23.5525, -46.6300, places, current = "Casa"))
    }

    @Test fun `lugar marcado a mao e sem posicao aprendida nao e mexido`() {
        assertNull(PlaceEngine.decide(-23.5700, -46.6300, places, current = "Transporte"))
        assertNull(PlaceEngine.decide(-23.5700, -46.6300, places, current = null))
        assertNull(PlaceEngine.decide(-23.5700, -46.6300, places, current = PlaceConfig.AWAY_LABEL))
    }
}
