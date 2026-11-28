package br.com.neurosense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import br.com.neurosense.data.EntryKind
import br.com.neurosense.data.SymptomStore
import br.com.neurosense.data.Episode
import br.com.neurosense.data.SYMPTOMS
import br.com.neurosense.data.Store
import br.com.neurosense.data.WATCH_MARK
import br.com.neurosense.live.LiveBus
import kotlin.math.roundToInt

private val OFFSETS = listOf(0 to "Agora", 5 to "5 min", 15 to "15 min", 30 to "30 min", 60 to "1 h", 120 to "2 h")
private val INTENSITY = listOf("", "Leve", "Fraca", "Média", "Forte", "Muito forte")

/**
 * Registro de um episódio. A leitura do relógio (batimento, tensão) e o lugar marcado entram sozinhos.
 * [editing] != null = completar/editar um registro existente (ex.: marcado pelo botão do relógio).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EpisodeForm(editing: Episode? = null, onDone: () -> Unit) {
    var offset by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf(editing?.symptoms.orEmpty().filter { it != WATCH_MARK }.toSet()) }
    var intensity by remember { mutableFloatStateOf((editing?.intensity ?: 3).toFloat()) }
    var meds by remember { mutableStateOf(editing?.medsTakenToday) }
    var note by remember { mutableStateOf(editing?.note.orEmpty()) }
    val body by LiveBus.body.collectAsState()
    val simulated by LiveBus.simulated.collectAsState()
    val custom by SymptomStore.custom.collectAsState()
    var newSymptom by remember { mutableStateOf("") }
    var extraMed by remember { mutableStateOf("") }
    // confere o lugar pelo GPS na hora do registro (se a pessoa ligou essa opção)
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(Unit) { if (editing == null) br.com.neurosense.live.AutoPlace.check(context, force = true) }
    // lista padrão + os que a pessoa criou + os que já estavam neste registro
    val allSymptoms = (SYMPTOMS + custom + editing?.symptoms.orEmpty().filter { it != WATCH_MARK }).distinct()

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
            .navigationBarsPadding().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SectionLabel(if (editing == null) "Novo registro" else "Completar registro", Red)
        Text(if (editing == null) "O que você está sentindo?" else "O que você sentiu?",
            style = MaterialTheme.typography.headlineMedium, color = Ink)

        // o que vai junto automaticamente
        val auto = if (editing != null) {
            listOfNotNull(
                "Marcado às ${dateTime(editing.startedAt)}",
                editing.hr?.let { "$it bpm" }, editing.stress?.let { "tensão $it" }, editing.place?.let { "lugar: $it" },
            )
        } else {
            val fresh = !simulated && body.hr > 0 && System.currentTimeMillis() - body.at < 60_000
            listOfNotNull(
                if (fresh) "${body.hr} bpm" else null,
                if (fresh) "tensão ${body.stress} (${body.level.label.lowercase()})" else null,
                Store.placeAt(System.currentTimeMillis())?.let { "lugar: $it" },
            )
        }
        Notice(BlueSoft, if (auto.isEmpty()) "Sem leitura do relógio agora. O registro vale do mesmo jeito."
        else "Vai junto automaticamente: " + auto.joinToString(" · "))

        if (editing == null) {
            Text("Quando começou?", style = MaterialTheme.typography.titleMedium, color = Ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OFFSETS.forEach { (min, label) ->
                    Chip(if (min == 0) label else "há $label", offset == min, { offset = min }, color = Ink)
                }
            }
        }

        Text("Sintomas", style = MaterialTheme.typography.titleMedium, color = Ink)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            allSymptoms.forEach { s ->
                Chip(s, s in selected, { selected = if (s in selected) selected - s else selected + s }, color = Red)
            }
        }
        // sintoma novo: entra na lista e fica disponível nos próximos registros
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                newSymptom, { newSymptom = it.take(40) }, label = { Text("Sintoma novo (não está na lista)") },
                singleLine = true, modifier = Modifier.weight(1f),
            )
            TextButton(enabled = newSymptom.isNotBlank(), onClick = {
                val name = newSymptom.trim()
                SymptomStore.add(name)
                selected = selected + (allSymptoms.firstOrNull { it.equals(name, true) } ?: name)
                newSymptom = ""
            }) { Text("Adicionar", fontSize = 16.sp) }
        }

        val level = intensity.roundToInt()
        Text("Intensidade: $level (${INTENSITY[level]})", style = MaterialTheme.typography.titleMedium, color = Ink)
        Slider(value = intensity, onValueChange = { intensity = it }, valueRange = 1f..5f, steps = 3)

        Text("Tomou o remédio hoje?", style = MaterialTheme.typography.titleMedium, color = Ink)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(true to "Sim", false to "Não", null to "Não sei").forEach { (v, label) ->
                Chip(label, meds == v, { meds = v })
            }
        }

        OutlinedTextField(
            value = extraMed,
            onValueChange = { extraMed = it.take(80) },
            label = { Text("Tomou outro remédio por causa disso? Qual e quanto (opcional)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )

        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text("Anotação (opcional): o que estava fazendo, gatilhos") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
        )
        DictateButton("Falar a anotação") { spoken -> note = appendDictation(note, spoken) }

        Button(
            onClick = {
                val symptoms = allSymptoms.filter { it in selected }
                // remédio extra tomado por causa do episódio: fica na linha do tempo e nos padrões
                if (extraMed.isNotBlank()) {
                    Store.addEntry(EntryKind.MED, extraMed.trim(), editing?.startedAt ?: (System.currentTimeMillis() - offset * 60_000L))
                }
                if (editing != null) {
                    Store.updateEpisode(editing.copy(symptoms = symptoms, intensity = level, medsTakenToday = meds, note = note.trim()))
                } else {
                    val now = System.currentTimeMillis()
                    val startedAt = now - offset * 60_000L
                    val (hr, stress) = LiveBus.snapshotAt(startedAt)
                    Store.addEpisode(
                        Episode(
                            id = now, startedAt = startedAt, symptoms = symptoms, intensity = level, medsTakenToday = meds,
                            note = note.trim(), hr = hr, stress = stress, place = Store.placeAt(startedAt),
                            signs = LiveBus.signsAt(startedAt),
                        )
                    )
                }
                onDone()
            },
            enabled = selected.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Red),
        ) { Text("Salvar registro", fontSize = 18.sp) }

        TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Cancelar", fontSize = 16.sp) }
    }
}
