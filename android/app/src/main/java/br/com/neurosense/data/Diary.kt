package br.com.neurosense.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Um relato de "Seu dia". [reply] = o que o ouvinte respondeu (vazio se o agente estava desligado). */
data class DiaryEntry(val at: Long, val text: String, val reply: String = "")

/**
 * Diário "Seu dia": o que a pessoa conta, a resposta do ouvinte e as anotações que o ouvinte vai
 * acumulando para conhecê-la. Tudo fica só no celular (diary.json na área privada do app).
 */
object DiaryStore {
    private const val MAX_ENTRIES = 400
    private var file: File? = null
    private var prefs: SharedPreferences? = null
    private val _entries = MutableStateFlow<List<DiaryEntry>>(emptyList())
    private val _notes = MutableStateFlow("")

    /** Do mais antigo ao mais novo. */
    val entries: StateFlow<List<DiaryEntry>> = _entries
    /** O que o ouvinte anotou sobre a pessoa até agora. Ela pode ler e apagar. */
    val notes: StateFlow<String> = _notes

    @Synchronized
    fun init(context: Context) {
        if (file != null) return
        val app = context.applicationContext
        file = File(app.filesDir, "diary.json")
        prefs = app.getSharedPreferences("diario", Context.MODE_PRIVATE)
        _notes.value = prefs?.getString("notes", "").orEmpty()
        _entries.value = runCatching {
            val arr = JSONArray(file!!.readText())
            (0 until arr.length()).map { i -> arr.getJSONObject(i).let { DiaryEntry(it.getLong("at"), it.getString("text"), it.optString("reply", "")) } }
        }.getOrDefault(emptyList()).sortedBy { it.at }
    }

    @Synchronized
    fun add(entry: DiaryEntry) {
        _entries.value = (_entries.value + entry).takeLast(MAX_ENTRIES)
        save()
    }

    @Synchronized
    fun setReply(at: Long, reply: String) {
        _entries.value = _entries.value.map { if (it.at == at) it.copy(reply = reply) else it }
        save()
    }

    @Synchronized
    fun delete(at: Long) {
        _entries.value = _entries.value.filterNot { it.at == at }
        save()
    }

    fun setNotes(text: String) {
        _notes.value = text
        prefs?.edit()?.putString("notes", text)?.apply()
    }

    private fun save() {
        val f = file ?: return
        val arr = JSONArray(_entries.value.map { JSONObject().put("at", it.at).put("text", it.text).put("reply", it.reply) })
        val tmp = File(f.parentFile, "diary.json.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }
}

/** Sintomas que a pessoa acrescentou à lista (aparecem junto dos sintomas padrão ao registrar). */
object SymptomStore {
    private var prefs: SharedPreferences? = null
    private val _custom = MutableStateFlow<List<String>>(emptyList())
    val custom: StateFlow<List<String>> = _custom

    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences("sintomas", Context.MODE_PRIVATE)
        _custom.value = prefs?.getString("custom", "").orEmpty().split('\n').filter { it.isNotBlank() }
    }

    fun add(name: String) {
        val clean = name.trim().take(40).replace('\n', ' ')
        if (clean.isEmpty() || _custom.value.any { it.equals(clean, true) } || SYMPTOMS.any { it.equals(clean, true) }) return
        _custom.value = _custom.value + clean
        prefs?.edit()?.putString("custom", _custom.value.joinToString("\n"))?.apply()
    }

    fun remove(name: String) {
        _custom.value = _custom.value - name
        prefs?.edit()?.putString("custom", _custom.value.joinToString("\n"))?.apply()
    }
}
