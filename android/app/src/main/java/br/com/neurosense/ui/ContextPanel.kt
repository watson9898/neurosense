package br.com.neurosense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import br.com.neurosense.data.ContextEntry
import br.com.neurosense.data.DEFAULT_FOODS
import br.com.neurosense.data.DEFAULT_HABITS
import br.com.neurosense.data.DEFAULT_PLACES
import br.com.neurosense.data.EntryKind
import br.com.neurosense.data.Store
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Switch
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import br.com.neurosense.data.PlaceConfig
import br.com.neurosense.data.PlaceStore
import br.com.neurosense.live.AutoPlace
import java.time.Instant

private val WHEN = listOf(0 to "Agora", 30 to "há 30 min", 60 to "há 1 h", 120 to "há 2 h")

/**
 * Registro rápido de contexto: onde está, o que comeu/bebeu e hábitos ou situações.
 * Um toque grava com o horário; o app cruza isso com as leituras do relógio e os episódios.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ContextPanel(entries: List<ContextEntry>) {
    val haptic = LocalHapticFeedback.current
    var offsetMin by remember { mutableIntStateOf(0) }
    var customFor by remember { mutableStateOf<EntryKind?>(null) }
    var showAll by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val autoOn by PlaceStore.auto.collectAsState()
    val saved by PlaceStore.places.collectAsState()
    var gpsNote by remember { mutableStateOf("") }
    // a chave só vale com a permissão de localização concedida
    val autoPlace = autoOn && AutoPlace.hasPermission(context)
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) { PlaceStore.setAuto(true); AutoPlace.check(context, force = true) }
        else gpsNote = "Sem a permissão de localização o app não consegue marcar o lugar sozinho."
    }

    val today = dayKey()
    val todayEntries = entries.filter { dayKeyOf(it.at) == today }
    val place = Store.placeAt(System.currentTimeMillis())

    fun options(kind: EntryKind, defaults: List<String>): List<String> {
        val custom = entries.filter { it.kind == kind && it.label !in defaults }
            .groupingBy { it.label }.eachCount().entries.sortedByDescending { it.value }.take(8).map { it.key }
        return defaults + custom
    }

    fun add(kind: EntryKind, label: String) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val at = System.currentTimeMillis() - if (kind == EntryKind.PLACE) 0L else offsetMin * 60_000L
        Store.addEntry(kind, label, at)
    }

    Panel {
        SectionLabel("Contexto de hoje", Blue)
        Text("Um toque registra", style = MaterialTheme.typography.titleLarge, color = Ink)
        Text("O app cruza isto com as leituras do relógio e com seus episódios.",
            style = MaterialTheme.typography.bodyMedium, color = Muted)

        Spacer(Modifier.height(14.dp))
        Text("Onde estou", style = MaterialTheme.typography.titleMedium, color = Ink)
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options(EntryKind.PLACE, DEFAULT_PLACES).filter { it != PlaceConfig.AWAY_LABEL }.forEach { p ->
                val known = saved.any { it.label == p }
                Chip(if (known) "$p ⌖" else p, selected = p == place, onClick = {
                    if (p != place) add(EntryKind.PLACE, p)
                    // com o GPS ligado, tocar no lugar estando nele ensina (ou corrige) onde ele fica
                    if (autoPlace) AutoPlace.learn(context, p) { ok -> gpsNote = if (ok) "O app aprendeu onde fica \"$p\"." else "Sem posição do GPS agora; tente de novo em um lugar aberto." }
                })
            }
            Chip("+ Outro", false, { customFor = EntryKind.PLACE })
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Marcar o lugar sozinho pelo GPS", style = MaterialTheme.typography.titleMedium, color = Ink)
                Text(
                    when {
                        !autoPlace -> "Desligado. A posição nunca sai do celular."
                        saved.isEmpty() -> "Ligado. Toque no nome do lugar quando estiver nele para o app aprender onde fica."
                        else -> "Ligado. Já conhece: ${saved.joinToString(", ") { it.label }}. Confere ao abrir o app e ao registrar um episódio."
                    },
                    style = MaterialTheme.typography.bodyMedium, color = Muted,
                )
            }
            Switch(checked = autoPlace, onCheckedChange = { on ->
                gpsNote = ""
                when {
                    !on -> PlaceStore.setAuto(false)
                    AutoPlace.hasPermission(context) -> { PlaceStore.setAuto(true); AutoPlace.check(context, force = true) }
                    else -> locationLauncher.launch(AutoPlace.PERMISSIONS)
                }
            })
        }
        if (gpsNote.isNotBlank()) Text(gpsNote, style = MaterialTheme.typography.bodyMedium, color = Teal)
        if (autoPlace && saved.isNotEmpty()) {
            TextButton(onClick = { saved.forEach { PlaceStore.forget(it.label) }; gpsNote = "Posições apagadas." }) {
                Text("Esquecer as posições aprendidas", color = Red)
            }
        }

        Spacer(Modifier.height(16.dp))
        Text("Comi / bebi", style = MaterialTheme.typography.titleMedium, color = Ink)
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            WHEN.forEach { (min, label) -> Chip(label, offsetMin == min, { offsetMin = min }, color = Ink) }
        }
        Spacer(Modifier.height(10.dp))
        EntryChips(EntryKind.FOOD, options(EntryKind.FOOD, DEFAULT_FOODS), todayEntries, ::add) { customFor = EntryKind.FOOD }

        Spacer(Modifier.height(16.dp))
        Text("Hábitos e situações", style = MaterialTheme.typography.titleMedium, color = Ink)
        Spacer(Modifier.height(8.dp))
        EntryChips(EntryKind.HABIT, options(EntryKind.HABIT, DEFAULT_HABITS), todayEntries, ::add) { customFor = EntryKind.HABIT }

        if (todayEntries.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            SectionLabel("Registrado hoje (${todayEntries.size})")
            val list = todayEntries.sortedByDescending { it.at }.let { if (showAll) it else it.take(4) }
            list.forEachIndexed { i, e ->
                if (i > 0) HorizontalDivider(color = Hairline)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(time(Instant.ofEpochMilli(e.at)), style = MaterialTheme.typography.titleMedium, color = Ink,
                        modifier = Modifier.width(64.dp))
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(e.label, style = MaterialTheme.typography.bodyLarge, color = Ink)
                        Text(when (e.kind) { EntryKind.FOOD -> "comida / bebida"; EntryKind.HABIT -> "hábito"; EntryKind.PLACE -> "lugar"; EntryKind.MED -> "remédio extra" },
                            style = MaterialTheme.typography.labelMedium, color = Muted)
                    }
                    IconButton(onClick = { Store.deleteEntry(e.id) }) {
                        Icon(Icons.Filled.Close, contentDescription = "Apagar registro ${e.label}", tint = Muted)
                    }
                }
            }
            if (todayEntries.size > 4) {
                TextButton(onClick = { showAll = !showAll }) {
                    Text(if (showAll) "Mostrar menos" else "Ver todos (${todayEntries.size})", color = Blue)
                }
            }
        }
    }

    customFor?.let { kind ->
        var text by remember(kind) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { customFor = null },
            containerColor = Color.White,
            title = { Text(when (kind) { EntryKind.PLACE -> "Outro lugar"; EntryKind.FOOD -> "Outra comida ou bebida"; EntryKind.HABIT -> "Outro hábito ou situação"; EntryKind.MED -> "Outro remédio" }) },
            text = {
                OutlinedTextField(text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Nome (fica salvo para os próximos toques)") })
            },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = { add(kind, text.trim()); customFor = null }) {
                    Text("Registrar", color = if (text.isNotBlank()) Blue else Muted)
                }
            },
            dismissButton = { TextButton(onClick = { customFor = null }) { Text("Cancelar", color = Blue) } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryChips(
    kind: EntryKind,
    options: List<String>,
    todayEntries: List<ContextEntry>,
    onAdd: (EntryKind, String) -> Unit,
    onCustom: () -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { label ->
            val n = todayEntries.count { it.kind == kind && it.label == label }
            Chip(if (n > 0) "$label · $n" else label, selected = n > 0, onClick = { onAdd(kind, label) },
                color = if (kind == EntryKind.FOOD) Amber else Teal)
        }
        Chip("+ Outro", false, onCustom)
    }
}
