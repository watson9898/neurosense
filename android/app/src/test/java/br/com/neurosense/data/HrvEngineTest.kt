package br.com.neurosense.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HrvEngineTest {
    @Test fun `poucos intervalos nao dao leitura`() {
        assertEquals(-1, HrvEngine.rmssd(List(9) { 800.0 }))
    }

    @Test fun `batimento perfeitamente regular da zero`() {
        assertEquals(0, HrvEngine.rmssd(List(20) { 800.0 }))
    }

    @Test fun `alternancia de 40 ms da rmssd 40`() {
        assertEquals(40, HrvEngine.rmssd(List(20) { if (it % 2 == 0) 800.0 else 840.0 }))
    }

    @Test fun `batida perdida nao infla a variabilidade`() {
        val rr = MutableList(20) { if (it % 2 == 0) 800.0 else 840.0 }
        rr[10] = 1600.0 // o sensor pulou uma batida
        assertEquals(40, HrvEngine.rmssd(rr))
    }

    @Test fun `so saltos grandes nao dao leitura`() {
        assertEquals(-1, HrvEngine.rmssd(List(20) { if (it % 2 == 0) 500.0 else 1500.0 }))
    }

    @Test fun `so intervalos com status normal entram`() {
        assertEquals(listOf(800, 790), HrvEngine.validIntervals(listOf(800, 0, 790, 810), listOf(0, 0, 0, -1)))
    }

    @Test fun `ponto de lote sem intervalo e lista ausente nao dao erro`() {
        assertEquals(emptyList<Int>(), HrvEngine.validIntervals(null, null))
        assertEquals(listOf(800), HrvEngine.validIntervals(listOf(800, null), null))
        assertEquals(emptyList<Int>(), HrvEngine.validIntervals(emptyList<Int>(), emptyList<Int>()))
    }

    @Test fun `intervalo fora de 30 a 200 bpm e descartado`() {
        assertTrue(HrvEngine.valid(800.0))
        assertFalse(HrvEngine.valid(250.0))
        assertFalse(HrvEngine.valid(2500.0))
    }
}
