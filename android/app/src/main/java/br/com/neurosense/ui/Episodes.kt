package br.com.neurosense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import br.com.neurosense.data.ContextEntry
import br.com.neurosense.data.CorrelationConfig
import br.com.neurosense.data.EntryKind
import br.com.neurosense.data.Episode
import br.com.neurosense.data.Store
import br.com.neurosense.data.WATCH_MARK
import br.com.neurosense.health.HealthRepo
import br.com.neurosense.health.Sample
import br.com.neurosense.live.SensorLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant

/** Comida e hábitos registrados nas 6 h antes de [ms]. */
fun contextBefore(entries: List<ContextEntry>, ms: Long): List<ContextEntry> =
    entries.filter { it.kind != EntryKind.PLACE && it.at in (ms - CorrelationConfig.FOOD_WINDOW_H * 3_600_000L)..ms }

@Composable
fun EpisodeDetail(episode: Episode, health: HealthRepo, hasHeartRate: Boolean, onEdit: () -> Unit, onBack: () -> Unit) {
    val start = Instant.ofEpochMilli(episode.startedAt)
    val from = start.minus(Duration.ofMinutes(60))
    val to = start.plus(Duration.ofMinutes(60))
    val entries by Store.entries.collectAsState()
    var hr by remember { mutableStateOf<List<Sample>?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    // leituras diretas do relógio + o que o Health Connect tiver nesse intervalo
    LaunchedEffect(episode.id, hasHeartRate) {
        val own = withContext(Dispatchers.IO) {
            SensorLog.rows(from.toEpochMilli(), to.toEpochMilli()).map { Sample(Instant.ofEpochMilli(it.t), it.hr.toDouble()) }
        }
        val hc = if (hasHeartRate) runCatching { health.heartRate(from, to) }.getOrElse { emptyList() } else emptyList()
        hr = (own + hc).sortedBy { it.time }
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar", tint = Blue) }
            Spacer(Modifier.width(4.dp))
            Column {
                SectionLabel("Episódio", Red)
                Text(dateTime(episode.startedAt), style = MaterialTheme.typography.headlineSmall, color = Ink)
            }
        }

        if (WATCH_MARK in episode.symptoms) {
            Notice(AmberSoft, "Momento marcado pelo botão do relógio. Toque em \"Completar registro\" para contar o que sentiu.")
        }

        InfoCard("O que você sentiu") {
            Text(episode.symptoms.joinToString(", "), style = MaterialTheme.typography.bodyLarge, color = Ink)
            Text("Intensidade: ${episode.intensity}/5", style = MaterialTheme.typography.bodyLarge, color = Ink)
            Text("Tomou remédio no dia: ${medsLabel(episode.medsTakenToday)}", style = MaterialTheme.typography.bodyLarge, color = Ink)
            if (episode.note.isNotBlank()) Text("Anotação: ${episode.note}", style = MaterialTheme.typography.bodyLarge, color = Ink)
        }

        InfoCard("Leitura automática na hora") {
            val parts = listOfNotNull(
                episode.hr?.let { "Batimento: $it bpm" },
                episode.stress?.let { "Tensão do corpo: $it de 100" },
                episode.place?.let { "Lugar: $it" },
                episode.signs.takeIf { it.isNotEmpty() }?.let { "Sinais alterados no relógio: ${it.joinToString(", ")}" },
            )
            if (parts.isEmpty()) Text("O relógio não enviou leitura nesse momento.", style = MaterialTheme.typography.bodyLarge, color = Muted)
            parts.forEach { Text(it, style = MaterialTheme.typography.bodyLarge, color = Ink) }
            val before = contextBefore(entries, episode.startedAt)
            Text(
                if (before.isEmpty()) "Nas 6 h antes: nada registrado."
                else "Nas 6 h antes: " + before.joinToString(", ") { "${it.label} (${time(Instant.ofEpochMilli(it.at))})" },
                style = MaterialTheme.typography.bodyLarge, color = Ink,
            )
        }

        InfoCard("Batimentos 1 h antes e 1 h depois") {
            val list = hr
            when {
                list == null -> Text("Carregando…", style = MaterialTheme.typography.bodyLarge, color = Muted)
                list.isEmpty() -> Text("O relógio não tinha dados nesse horário (estava no pulso e conectado?).",
                    style = MaterialTheme.typography.bodyLarge, color = Muted)
                else -> {
                    LineChart(list, from, to, marker = start)
                    Text("Linha vermelha = início dos sintomas.", style = MaterialTheme.typography.bodyMedium, color = Muted)
                    val before = list.filter { it.time.isBefore(start.minus(Duration.ofMinutes(10))) }
                    val around = list.filter {
                        !it.time.isBefore(start.minus(Duration.ofMinutes(10))) && it.time.isBefore(start.plus(Duration.ofMinutes(30)))
                    }
                    if (before.isNotEmpty()) Text("Média antes: ${before.map { it.value }.average().toInt()} bpm",
                        style = MaterialTheme.typography.bodyLarge, color = Ink)
                    if (around.isNotEmpty()) {
                        val peak = around.maxBy { it.value }
                        Text("Máximo perto do episódio: ${peak.value.toInt()} bpm às ${time(peak.time)}",
                            style = MaterialTheme.typography.bodyLarge, color = Ink)
                    }
                }
            }
        }

        PrimaryButton(if (WATCH_MARK in episode.symptoms) "Completar registro" else "Editar registro", Blue, onEdit)
        TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Apagar este registro", color = Red)
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = Color.White,
            title = { Text("Apagar registro?") },
            text = { Text("Este episódio será apagado do celular.") },
            confirmButton = {
                TextButton(onClick = { Store.deleteEpisode(episode.id); confirmDelete = false; onBack() }) { Text("Apagar", color = Red) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar", color = Blue) } },
        )
    }
}

fun medsLabel(v: Boolean?) = when (v) { true -> "sim"; false -> "não"; null -> "não sabe" }

/** CSV para levar ao médico: cada episódio com a leitura do relógio e o contexto das 6 h anteriores. */
fun episodesCsv(list: List<Episode>, entries: List<ContextEntry> = emptyList()): String {
    fun esc(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
    val sb = StringBuilder("data_hora;sintomas;intensidade;tomou_remedio;bpm;tensao_0_100;sinais_no_relogio;lugar;contexto_6h_antes;origem;anotacao\n")
    list.sortedBy { it.startedAt }.forEach { e ->
        sb.append(dateTime(e.startedAt)).append(';')
            .append(esc(e.symptoms.joinToString(", "))).append(';')
            .append(e.intensity).append(';')
            .append(medsLabel(e.medsTakenToday)).append(';')
            .append(e.hr?.toString().orEmpty()).append(';')
            .append(e.stress?.toString().orEmpty()).append(';')
            .append(esc(e.signs.joinToString(", "))).append(';')
            .append(esc(e.place.orEmpty())).append(';')
            .append(esc(contextBefore(entries, e.startedAt).joinToString(", ") { it.label })).append(';')
            .append(e.source).append(';')
            .append(esc(e.note)).append('\n')
    }
    return sb.toString()
}
