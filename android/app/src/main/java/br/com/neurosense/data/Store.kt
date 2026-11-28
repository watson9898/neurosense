package br.com.neurosense.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Armazenamento local simples em arquivos JSON dentro da área privada do app
 * (ninguém além do app lê; nada sai do celular).
 * As gravações são sincronizadas: chegam da tela, das notificações e do serviço do relógio.
 */
object Store {
    private lateinit var dir: File

    private val _episodes = MutableStateFlow<List<Episode>>(emptyList())
    private val _meds = MutableStateFlow<List<Medication>>(emptyList())
    private val _doses = MutableStateFlow<List<DoseLog>>(emptyList())
    private val _moods = MutableStateFlow<List<MoodLog>>(emptyList())
    private val _entries = MutableStateFlow<List<ContextEntry>>(emptyList())

    val episodes: StateFlow<List<Episode>> = _episodes
    val meds: StateFlow<List<Medication>> = _meds
    val doses: StateFlow<List<DoseLog>> = _doses
    val moods: StateFlow<List<MoodLog>> = _moods
    /** Comida, hábitos e lugares, em ordem de horário. */
    val entries: StateFlow<List<ContextEntry>> = _entries
    private val _alerts = MutableStateFlow<List<AlertLog>>(emptyList())
    /** Avisos de "sinais coincidindo" já disparados, do mais antigo ao mais novo. */
    val alerts: StateFlow<List<AlertLog>> = _alerts

    @Synchronized
    fun init(context: Context) {
        if (::dir.isInitialized) return
        dir = context.applicationContext.filesDir
        _alerts.value = readArray("alerts.json").map {
            AlertLog(it.getLong("at"), it.getJSONArray("signs").strings(), it.optBoolean("falseAlarm", false))
        }.sortedBy { it.at }
        _episodes.value = readArray("episodes.json").map(::episodeFrom).sortedByDescending { it.startedAt }
        _meds.value = readArray("meds.json").map(::medFrom)
        _doses.value = readArray("doses.json").map(::doseFrom)
        _moods.value = readArray("moods.json").map { MoodLog(it.getLong("at"), it.getInt("level")) }.sortedBy { it.at }
        _entries.value = readArray("context.json").mapNotNull(::entryFrom).sortedBy { it.at }
    }

    // ---------- avisos de sinais coincidindo ----------
    @Synchronized
    fun addAlert(a: AlertLog) {
        _alerts.value = (_alerts.value + a).takeLast(300)
        saveAlerts()
    }

    @Synchronized
    fun markFalseAlarm(at: Long, value: Boolean = true) {
        _alerts.value = _alerts.value.map { if (it.at == at) it.copy(falseAlarm = value) else it }
        saveAlerts()
    }

    private fun saveAlerts() = writeArray("alerts.json", _alerts.value.map { a ->
        JSONObject().put("at", a.at).put("signs", JSONArray(a.signs)).put("falseAlarm", a.falseAlarm)
    })

    // ---------- contexto (comida, hábitos, lugares) ----------
    @Synchronized
    fun addEntry(kind: EntryKind, label: String, at: Long = System.currentTimeMillis()) {
        val clean = label.trim()
        if (clean.isEmpty()) return
        var id = System.currentTimeMillis()
        while (_entries.value.any { it.id == id }) id++
        _entries.value = (_entries.value + ContextEntry(id, at, kind, clean)).sortedBy { it.at }
        saveEntries()
    }

    @Synchronized
    fun deleteEntry(id: Long) {
        _entries.value = _entries.value.filterNot { it.id == id }
        saveEntries()
    }

    /** Lugar atual: o último marcado nas últimas [CorrelationConfig.PLACE_MAX_H] horas. */
    fun placeAt(ms: Long): String? =
        _entries.value.lastOrNull { it.kind == EntryKind.PLACE && it.at <= ms }
            ?.takeIf { ms - it.at <= CorrelationConfig.PLACE_MAX_H * 3_600_000L }?.label

    // ---------- remédios: doses ----------
    /** Marca a dose como tomada (sem efeito se já estiver marcada). Usado pela notificação. */
    @Synchronized
    fun markTaken(medId: Long, day: String, time: String) {
        if (_doses.value.any { it.medId == medId && it.day == day && it.time == time }) return
        _doses.value = _doses.value + DoseLog(medId, day, time, System.currentTimeMillis())
        saveDoses()
    }

    // ---------- episódios ----------
    /** Adiciona; se já existir um com o mesmo id (reenvio do relógio), não duplica. */
    @Synchronized
    fun addEpisode(e: Episode): Boolean {
        if (_episodes.value.any { it.id == e.id }) return false
        _episodes.value = (_episodes.value + e).sortedByDescending { it.startedAt }
        saveEpisodes()
        return true
    }

    @Synchronized
    fun updateEpisode(e: Episode) {
        _episodes.value = _episodes.value.map { if (it.id == e.id) e else it }.sortedByDescending { it.startedAt }
        saveEpisodes()
    }

    @Synchronized
    fun deleteEpisode(id: Long) {
        _episodes.value = _episodes.value.filterNot { it.id == id }
        saveEpisodes()
    }

    // ---------- remédios ----------
    @Synchronized
    fun addMed(m: Medication) {
        _meds.value = _meds.value + m
        saveMeds()
    }

    @Synchronized
    fun deleteMed(id: Long) {
        _meds.value = _meds.value.filterNot { it.id == id }
        _doses.value = _doses.value.filterNot { it.medId == id }
        saveMeds(); saveDoses()
    }

    /** Marca ou desmarca a dose de [time] no dia [day]. */
    @Synchronized
    fun toggleDose(medId: Long, day: String, time: String) {
        val existing = _doses.value.firstOrNull { it.medId == medId && it.day == day && it.time == time }
        _doses.value = if (existing != null) {
            _doses.value - existing
        } else {
            _doses.value + DoseLog(medId, day, time, System.currentTimeMillis())
        }
        saveDoses()
    }

    // ---------- persistência ----------
    private fun saveEpisodes() = writeArray("episodes.json", _episodes.value.map { e ->
        JSONObject()
            .put("id", e.id)
            .put("startedAt", e.startedAt)
            .put("symptoms", JSONArray(e.symptoms))
            .put("intensity", e.intensity)
            .put("medsTakenToday", e.medsTakenToday ?: JSONObject.NULL)
            .put("note", e.note)
            .put("hr", e.hr ?: JSONObject.NULL)
            .put("stress", e.stress ?: JSONObject.NULL)
            .put("place", e.place ?: JSONObject.NULL)
            .put("source", e.source)
            .put("signs", JSONArray(e.signs))
    })

    private fun saveMeds() = writeArray("meds.json", _meds.value.map { m ->
        JSONObject()
            .put("id", m.id)
            .put("name", m.name)
            .put("dose", m.dose)
            .put("times", JSONArray(m.times))
    })

    private fun saveDoses() = writeArray("doses.json", _doses.value.map { d ->
        JSONObject()
            .put("medId", d.medId)
            .put("day", d.day)
            .put("time", d.time)
            .put("takenAt", d.takenAt)
    })

    private fun saveEntries() = writeArray("context.json", _entries.value.map { e ->
        JSONObject().put("id", e.id).put("at", e.at).put("kind", e.kind.name).put("label", e.label)
    })

    private fun episodeFrom(o: JSONObject) = Episode(
        id = o.getLong("id"),
        startedAt = o.getLong("startedAt"),
        symptoms = o.getJSONArray("symptoms").strings(),
        intensity = o.optInt("intensity", 3),
        medsTakenToday = if (o.isNull("medsTakenToday")) null else o.getBoolean("medsTakenToday"),
        note = o.optString("note", ""),
        hr = if (o.isNull("hr")) null else o.getInt("hr"),
        stress = if (o.isNull("stress")) null else o.getInt("stress"),
        place = if (o.isNull("place")) null else o.getString("place"),
        source = o.optString("source", "celular"),
        signs = o.optJSONArray("signs")?.strings().orEmpty(),
    )

    private fun medFrom(o: JSONObject) = Medication(
        id = o.getLong("id"),
        name = o.getString("name"),
        dose = o.optString("dose", ""),
        times = o.getJSONArray("times").strings(),
    )

    private fun doseFrom(o: JSONObject) = DoseLog(
        medId = o.getLong("medId"),
        day = o.getString("day"),
        time = o.getString("time"),
        takenAt = o.getLong("takenAt"),
    )

    private fun entryFrom(o: JSONObject): ContextEntry? {
        val kind = runCatching { EntryKind.valueOf(o.getString("kind")) }.getOrNull() ?: return null
        return ContextEntry(o.getLong("id"), o.getLong("at"), kind, o.getString("label"))
    }

    private fun JSONArray.strings() = (0 until length()).map { getString(it) }

    private fun readArray(name: String): List<JSONObject> {
        val f = File(dir, name)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map { arr.getJSONObject(it) }
        } catch (e: Exception) {
            // Arquivo corrompido: guarda uma cópia para não perder dados e começa vazio.
            f.copyTo(File(dir, "$name.corrompido-${System.currentTimeMillis()}"), overwrite = true)
            emptyList()
        }
    }

    /** Grava em arquivo temporário e renomeia, para não corromper se o app fechar no meio. */
    private fun writeArray(name: String, items: List<JSONObject>) {
        val tmp = File(dir, "$name.tmp")
        tmp.writeText(JSONArray(items).toString())
        val target = File(dir, name)
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
    }
}
