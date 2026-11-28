package br.com.neurosense.ble

import android.content.Context
import java.io.File

/** Pacotes brutos do relógio BLE antigo (para decifrar o protocolo). "epochMs hex" por linha, até 2 MB. */
object RawLog {
    private const val MAX_BYTES = 2_000_000L
    private var file: File? = null

    fun init(context: Context) {
        if (file == null) file = File(context.applicationContext.filesDir, "watch_raw.log")
    }

    fun add(hex: String) {
        val f = file ?: return
        if (f.length() > MAX_BYTES) return
        runCatching { f.appendText("${System.currentTimeMillis()} $hex\n") }
    }
}
