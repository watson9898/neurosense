package br.com.neurosense.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.neurosense.data.AuraConfig
import br.com.neurosense.data.AuraEngine
import br.com.neurosense.data.AuraState
import br.com.neurosense.data.Sign
import br.com.neurosense.data.Store
import br.com.neurosense.data.AlarmMode
import br.com.neurosense.live.AlarmSettings
import br.com.neurosense.live.AuraAlert
import br.com.neurosense.live.WearLink
import java.time.Instant
import kotlin.math.abs

/**
 * Os sinais que você relata antes de um déjà vu (suor, pele quente ou fria, tremor, tensão), cada um
 * comparado com os seus minutos anteriores. Quando dois ou mais se alteram juntos, o app apita.
 */
@Composable
fun SignsBlock(aura: AuraState, bodyStress: Int, simulated: Boolean, now: Long) {
    val context = LocalContext.current
    val alerts by Store.alerts.collectAsState()
    val episodes by Store.episodes.collectAsState()
    val info by WearLink.watchInfo.collectAsState()

    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Paper).padding(14.dp)) {
        Text("Sinais de alerta", style = MaterialTheme.typography.titleMedium, color = Ink)
        Text("Comparados com os seus últimos minutos. Dois ou mais juntos, parado: o app avisa.",
            style = MaterialTheme.typography.bodyMedium, color = Muted)
        Spacer(Modifier.height(8.dp))

        SignRow(
            "Suor (EDA)", aura.eda?.let { String.format(ptBrLocale, "%.2f µS", it) },
            aura.edaRisePct?.let { pct(it) }, Sign.SWEAT in aura.active, Sign.SWEAT in aura.available,
        )
        val tempOn = Sign.HEAT in aura.active || Sign.COLD in aura.active
        SignRow(
            when { Sign.HEAT in aura.active -> "Pele esquentando"; Sign.COLD in aura.active -> "Pele esfriando"; else -> "Temperatura da pele" },
            aura.skin?.let { dec1(it) + " °C" },
            aura.skinDelta?.let { (if (it >= 0.05) "+" else if (it <= -0.05) "−" else "") + dec1(abs(it)) + " °C" },
            tempOn, Sign.HEAT in aura.available,
        )
        SignRow("Tremor", aura.tremor?.let { "$it de 100" }, null, Sign.TREMOR in aura.active, Sign.TREMOR in aura.available)
        SignRow("Tensão", "$bodyStress de 100", null, Sign.TENSION in aura.active, Sign.TENSION in aura.available)

        if (aura.coinciding) {
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(RedSoft).padding(12.dp)
                    .semantics { contentDescription = "Aviso: sinais coincidindo" },
            ) {
                Column {
                    Text("Sinais coincidindo agora", style = MaterialTheme.typography.titleMedium, color = RedDeep,
                        fontWeight = FontWeight.Bold)
                    aura.reasons.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium, color = Ink) }
                    Spacer(Modifier.height(4.dp))
                    Text("É o conjunto que você relata antes de um déjà vu. Não é certeza: se puder, pare o que está " +
                        "fazendo e fique em um lugar seguro." + if (simulated) " (Simulação: o aviso sonoro não toca.)" else "",
                        style = MaterialTheme.typography.bodyMedium, color = Ink)
                }
            }
        } else if (aura.moving && aura.active.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text("Você está em movimento: suor e calor são esperados, o aviso fica em espera.",
                style = MaterialTheme.typography.bodyMedium, color = Muted)
        }

        if (!simulated) {
            val missingSkin = Sign.SWEAT !in aura.available && aura.eda == null
            if (missingSkin) {
                Spacer(Modifier.height(6.dp))
                Text(
                    if (info.isNotBlank()) "Relógio: $info"
                    else "Suor e temperatura da pele dependem do Galaxy Watch 8 com a biblioteca de sensores da Samsung (veja o README).",
                    style = MaterialTheme.typography.bodyMedium, color = Muted,
                )
            } else if (aura.available.size < 4 && aura.eda != null) {
                Spacer(Modifier.height(6.dp))
                Text("Aprendendo o seu normal: a comparação começa depois de uns 2 minutos de leitura.",
                    style = MaterialTheme.typography.bodyMedium, color = Muted)
            }

            // último aviso e retorno da pessoa: é assim que os limiares serão ajustados
            val last = alerts.lastOrNull()
            if (last != null) {
                Spacer(Modifier.height(8.dp))
                val confirmed = AuraEngine.confirmed(alerts, episodes)
                val falses = alerts.count { it.falseAlarm }
                Text("Avisos até agora: ${alerts.size} · com episódio registrado: $confirmed · alarme falso: $falses",
                    style = MaterialTheme.typography.bodyMedium, color = Ink)
                if (now - last.at < 6 * 3_600_000L) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Último: ${time(Instant.ofEpochMilli(last.at))} (${last.signs.joinToString(", ")})",
                            style = MaterialTheme.typography.bodyMedium, color = Muted, modifier = Modifier.weight(1f))
                        TextButton(onClick = { Store.markFalseAlarm(last.at, !last.falseAlarm) }) {
                            Text(if (last.falseAlarm) "Desfazer" else "Foi alarme falso", color = Blue)
                        }
                    }
                }
            }
        }
    }
}

/** Como o aviso toca (som, vibração, os dois ou silencioso) e um botão para experimentar. Vale no celular e no relógio. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun AlarmModeRow() {
    val context = LocalContext.current
    val mode by AlarmSettings.mode.collectAsState()
    Text("Como avisar quando os sinais coincidirem", style = MaterialTheme.typography.titleMedium, color = Ink)
    Spacer(Modifier.height(6.dp))
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
    ) {
        AlarmMode.entries.forEach { m -> Chip(m.label, m == mode, { AlarmSettings.set(m) }) }
    }
    if (mode == AlarmMode.SILENT) {
        Text("Silencioso: o aviso só aparece na tela do celular e do relógio.",
            style = MaterialTheme.typography.bodyMedium, color = Muted)
    }
    TextButton(onClick = { AuraAlert.fire(context, listOf("suor", "tremor"), test = true) }) {
        Text("Testar o aviso", color = Blue)
    }
}

private val ptBrLocale = java.util.Locale("pt", "BR")
private fun pct(v: Int) = (if (v > 0) "+" else if (v < 0) "−" else "") + abs(v) + "%"

/** Uma linha por sinal: nome, valor, variação e o estado escrito (a cor nunca é a única pista). */
@Composable
private fun SignRow(name: String, value: String?, delta: String?, active: Boolean, available: Boolean) {
    val dot by animateColorAsState(if (active) Red else if (available) Teal else Hairline, tween(400), label = "sign")
    val state = when {
        active -> "alterado"
        available -> "normal"
        value != null -> "aprendendo"
        else -> "sem sensor"
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(10.dp))
        Text(name, style = MaterialTheme.typography.bodyLarge, color = Ink, modifier = Modifier.weight(1f),
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
        Column(horizontalAlignment = Alignment.End) {
            Text(listOfNotNull(value, delta).joinToString("  ").ifEmpty { "--" },
                style = MaterialTheme.typography.bodyLarge, color = Ink)
            Text(state, style = MaterialTheme.typography.labelMedium, color = if (active) RedDeep else Muted)
        }
    }
}
