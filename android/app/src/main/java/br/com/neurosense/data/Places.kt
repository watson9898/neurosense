package br.com.neurosense.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Um lugar que o app aprendeu onde fica (a pessoa tocou no nome estando nele). */
data class SavedPlace(val label: String, val lat: Double, val lon: Double)

object PlaceConfig {
    /** Até esta distância do ponto aprendido conta como estar no lugar. */
    const val RADIUS_M = 150.0
    /** Além disto de todos os lugares conhecidos, o lugar marcado deixa de valer. */
    const val AWAY_M = 400.0
    /** Posição com erro maior que isto (ex.: só pela antena de celular) é ignorada. */
    const val MAX_ACCURACY_M = 120f
    /** Nome usado quando a pessoa saiu do lugar marcado e não está em nenhum lugar conhecido. */
    const val AWAY_LABEL = "Outro lugar"
    /** Intervalo mínimo entre duas consultas ao GPS. */
    const val CHECK_EVERY_MS = 120_000L
}

/** Decide o lugar a partir da posição. Sem Android aqui, para poder testar. */
object PlaceEngine {
    private const val EARTH_M = 6_371_000.0

    /** Distância em metros entre dois pontos (fórmula de haversine). */
    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    /** O lugar conhecido mais próximo dentro do raio, ou null. */
    fun nearest(lat: Double, lon: Double, places: List<SavedPlace>, radiusM: Double = PlaceConfig.RADIUS_M): SavedPlace? =
        places.minByOrNull { distanceM(lat, lon, it.lat, it.lon) }?.takeIf { distanceM(lat, lon, it.lat, it.lon) <= radiusM }

    /**
     * O que marcar agora, dado o lugar marcado no momento ([current], null = nenhum): o nome de um lugar
     * conhecido onde a pessoa chegou, [PlaceConfig.AWAY_LABEL] se ela saiu do lugar marcado, ou null = não mexer.
     */
    fun decide(lat: Double, lon: Double, places: List<SavedPlace>, current: String?): String? {
        nearest(lat, lon, places)?.let { return it.label.takeIf { l -> l != current } }
        // longe de tudo: só encerra o lugar marcado se o app sabe onde ele fica (senão foi marcado à mão e vale)
        val here = places.firstOrNull { it.label == current } ?: return null
        return PlaceConfig.AWAY_LABEL.takeIf { distanceM(lat, lon, here.lat, here.lon) > PlaceConfig.AWAY_M }
    }
}

/** Lugares aprendidos e a opção de marcar o lugar sozinho. As coordenadas ficam só no celular. */
object PlaceStore {
    private var prefs: SharedPreferences? = null
    private val _auto = MutableStateFlow(false)
    private val _places = MutableStateFlow<List<SavedPlace>>(emptyList())
    val auto: StateFlow<Boolean> = _auto
    val places: StateFlow<List<SavedPlace>> = _places

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("lugares", Context.MODE_PRIVATE)
        prefs = p
        _auto.value = p.getBoolean("auto", false)
        _places.value = runCatching {
            val arr = JSONArray(p.getString("places", "[]"))
            (0 until arr.length()).map { i -> arr.getJSONObject(i).let { SavedPlace(it.getString("label"), it.getDouble("lat"), it.getDouble("lon")) } }
        }.getOrDefault(emptyList())
    }

    fun setAuto(on: Boolean) {
        _auto.value = on
        prefs?.edit()?.putBoolean("auto", on)?.apply()
    }

    @Synchronized
    fun learn(label: String, lat: Double, lon: Double) {
        if (label == PlaceConfig.AWAY_LABEL) return
        save(_places.value.filterNot { it.label == label } + SavedPlace(label, lat, lon))
    }

    @Synchronized
    fun forget(label: String) = save(_places.value.filterNot { it.label == label })

    private fun save(list: List<SavedPlace>) {
        _places.value = list
        val arr = JSONArray(list.map { JSONObject().put("label", it.label).put("lat", it.lat).put("lon", it.lon) })
        prefs?.edit()?.putString("places", arr.toString())?.apply()
    }
}
