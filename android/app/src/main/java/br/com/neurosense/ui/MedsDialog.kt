package br.com.neurosense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.neurosense.data.Medication
import br.com.neurosense.data.Store

private val TIME_RE = Regex("^([01]?\\d|2[0-3]):([0-5]\\d)$")

/** Cadastrar e remover remédios. [onChanged] reagenda/cancela os lembretes. */
@Composable
fun ManageMedsDialog(onDismiss: () -> Unit, onChanged: (added: Medication?, removed: Medication?) -> Unit) {
    val meds by Store.meds.collectAsState()
    var name by remember { mutableStateOf("") }
    var dose by remember { mutableStateOf("") }
    var times by remember { mutableStateOf("08:00") }
    var toRemove by remember { mutableStateOf<Medication?>(null) }
    val parsed = times.split(',', ';', ' ').map { it.trim() }.filter { it.isNotEmpty() }
    val timesOk = parsed.isNotEmpty() && parsed.all { TIME_RE.matches(it) }
    val valid = name.isNotBlank() && timesOk

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = androidx.compose.ui.graphics.Color.White,
        title = { Text("Remédios", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                meds.forEach { m ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (m.dose.isBlank()) m.name else "${m.name} · ${m.dose}", style = MaterialTheme.typography.bodyLarge, color = Ink)
                            Text(m.times.joinToString("  "), style = MaterialTheme.typography.bodyMedium, color = Muted)
                        }
                        TextButton(onClick = { toRemove = m }) { Text("Remover", color = Red) }
                    }
                    HorizontalDivider(color = Hairline)
                }
                Spacer(Modifier.height(4.dp))
                SectionLabel("Novo remédio", Blue)
                OutlinedTextField(name, { name = it }, label = { Text("Nome") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(dose, { dose = it }, label = { Text("Dose (ex.: 500 mg)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    times, { times = it },
                    label = { Text("Horários (ex.: 08:00, 20:00)") },
                    supportingText = { Text(if (timesOk) "${parsed.size}x ao dia" else "Use o formato HH:mm, separados por vírgula") },
                    isError = !timesOk, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    enabled = valid,
                    onClick = {
                        val norm = parsed.map { t -> t.split(':').let { "%02d:%s".format(it[0].toInt(), it[1]) } }.distinct().sorted()
                        val med = Medication(System.currentTimeMillis(), name.trim(), dose.trim(), norm)
                        Store.addMed(med)
                        onChanged(med, null)
                        name = ""; dose = ""; times = "08:00"
                    },
                ) { Text("Adicionar remédio", color = if (valid) Blue else Muted) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Concluir", color = Blue) } },
    )

    toRemove?.let { m ->
        AlertDialog(
            onDismissRequest = { toRemove = null },
            containerColor = androidx.compose.ui.graphics.Color.White,
            title = { Text("Remover ${m.name}?") },
            text = { Text("Os lembretes e o histórico de doses deste remédio serão apagados.") },
            confirmButton = {
                TextButton(onClick = { Store.deleteMed(m.id); onChanged(null, m); toRemove = null }) { Text("Remover", color = Red) }
            },
            dismissButton = { TextButton(onClick = { toRemove = null }) { Text("Cancelar", color = Blue) } },
        )
    }
}
