package br.com.neurosense.data

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Texto que o relógio envia em /ns/info quando o sensor de pulso diz que ele foi tirado do braço. */
const val OFF_WRIST_INFO = "relógio fora do pulso"

object HrvConfig {
    /** Intervalo entre batidas aceito (ms): 30 a 200 bpm. Fora disso é falha de leitura. */
    const val MIN_MS = 300.0
    const val MAX_MS = 2000.0
    /** Diferença entre dois intervalos seguidos acima disto = batida perdida pelo sensor, não variação real. */
    const val MAX_JUMP_MS = 250.0
    /** Quantos intervalos recentes entram na conta (cerca de 30 a 40 s). */
    const val KEEP = 40
    const val MIN_INTERVALS = 10
    const val MIN_PAIRS = 8
}

/** Variabilidade da frequência cardíaca (RMSSD) a partir dos intervalos entre batidas. */
object HrvEngine {
    fun valid(ms: Double) = ms in HrvConfig.MIN_MS..HrvConfig.MAX_MS

    /**
     * Intervalos aproveitáveis de uma leitura do SDK da Samsung: [ibi] em ms e [status] de cada um
     * (0 = normal, -1 = erro; as duas listas têm o mesmo tamanho). Sem lista de status, só vale a faixa de [valid].
     * Valores nulos (pontos de lote sem intervalo) são ignorados.
     */
    fun validIntervals(ibi: List<*>?, status: List<*>?): List<Int> {
        if (ibi == null) return emptyList()
        return ibi.mapIndexedNotNull { i, v ->
            val ms = (v as? Number)?.toInt() ?: return@mapIndexedNotNull null
            val st = (status?.getOrNull(i) as? Number)?.toInt()
            ms.takeIf { valid(it.toDouble()) && (st == null || st == 0) }
        }
    }

    /** RMSSD em ms dos intervalos [rr] (do mais antigo ao mais novo); -1 se não há dados suficientes. */
    fun rmssd(rr: List<Double>): Int {
        if (rr.size < HrvConfig.MIN_INTERVALS) return -1
        var sum = 0.0
        var n = 0
        for (i in 1 until rr.size) {
            val d = rr[i] - rr[i - 1]
            if (abs(d) < HrvConfig.MAX_JUMP_MS) { sum += d * d; n++ }
        }
        return if (n < HrvConfig.MIN_PAIRS) -1 else sqrt(sum / n).roundToInt()
    }
}
