package br.com.neurosense.live

import android.content.Context
import android.content.SharedPreferences
import br.com.neurosense.data.AlarmMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Como o aviso de sinais coincidindo toca: som, vibração, os dois ou silencioso. Vale no celular e no relógio. */
object AlarmSettings {
    private const val KEY = "alarmMode"
    private var prefs: SharedPreferences? = null
    private val _mode = MutableStateFlow(AlarmMode.BOTH)
    val mode: StateFlow<AlarmMode> = _mode

    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences("neurosense", Context.MODE_PRIVATE)
        _mode.value = AlarmMode.of(prefs?.getString(KEY, null))
    }

    fun set(mode: AlarmMode) {
        _mode.value = mode
        prefs?.edit()?.putString(KEY, mode.name)?.apply()
    }
}
