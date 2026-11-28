package br.com.neurosense.live

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import br.com.neurosense.data.EntryKind
import br.com.neurosense.data.PlaceConfig
import br.com.neurosense.data.PlaceEngine
import br.com.neurosense.data.PlaceStore
import br.com.neurosense.data.Store

/**
 * Lugar marcado sozinho pelo GPS do celular. Só consulta a posição com o app aberto (ao abrir, ao voltar
 * para ele e ao registrar um episódio); não há rastreamento em segundo plano. A posição nunca sai do celular:
 * serve só para comparar com os lugares que a pessoa ensinou e gravar o NOME do lugar.
 */
object AutoPlace {
    val PERMISSIONS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    @Volatile private var lastCheckAt = 0L

    fun hasPermission(context: Context) = PERMISSIONS.any {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun active(context: Context) = PlaceStore.auto.value && hasPermission(context)

    /** A pessoa tocou em [label] estando no lugar: guarda onde ele fica. [onResult] diz se conseguiu a posição. */
    fun learn(context: Context, label: String, onResult: (Boolean) -> Unit = {}) {
        if (!active(context)) return onResult(false)
        locate(context) { loc ->
            if (loc != null) PlaceStore.learn(label, loc.latitude, loc.longitude)
            onResult(loc != null)
        }
    }

    /** Compara a posição de agora com os lugares aprendidos e marca a chegada ou a saída. */
    fun check(context: Context, force: Boolean = false) {
        if (!active(context) || PlaceStore.places.value.isEmpty()) return
        val now = System.currentTimeMillis()
        if (!force && now - lastCheckAt < PlaceConfig.CHECK_EVERY_MS) return
        lastCheckAt = now
        locate(context) { loc ->
            loc ?: return@locate
            val at = System.currentTimeMillis()
            PlaceEngine.decide(loc.latitude, loc.longitude, PlaceStore.places.value, Store.placeAt(at))
                ?.let { Store.addEntry(EntryKind.PLACE, it, at) }
        }
    }

    /** Posição atual com erro aceitável, ou null. O retorno chega na thread principal. */
    @SuppressLint("MissingPermission")
    private fun locate(context: Context, onResult: (Location?) -> Unit) {
        val app = context.applicationContext
        val lm = app.getSystemService(LocationManager::class.java) ?: return onResult(null)
        fun good(l: Location?) = l?.takeIf { !it.hasAccuracy() || it.accuracy <= PlaceConfig.MAX_ACCURACY_M }
        runCatching {
            val enabled = lm.getProviders(true)
            // um provedor pode estar ligado e sem posição (ex.: sem sinal): tenta o seguinte antes de desistir
            val providers = listOfNotNull(
                if (Build.VERSION.SDK_INT >= 31) LocationManager.FUSED_PROVIDER else null,
                LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER,
            ).filter { it in enabled }
            fun lastKnown() = good(enabled.mapNotNull { lm.getLastKnownLocation(it) }
                .filter { System.currentTimeMillis() - it.time < 5 * 60_000L }.minByOrNull { it.accuracy })
            fun tryAt(i: Int) {
                when {
                    Build.VERSION.SDK_INT < 30 -> onResult(lastKnown())
                    i >= providers.size -> onResult(lastKnown())
                    else -> lm.getCurrentLocation(providers[i], null, app.mainExecutor) { loc ->
                        val ok = good(loc)
                        if (ok != null) onResult(ok) else tryAt(i + 1)
                    }
                }
            }
            tryAt(0)
        }.onFailure { onResult(null) }
    }
}
