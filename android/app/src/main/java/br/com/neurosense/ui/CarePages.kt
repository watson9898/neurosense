package br.com.neurosense.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import br.com.neurosense.agent.AgentRunner
import br.com.neurosense.agent.AgentStore
import br.com.neurosense.agent.ListenerConfig
import br.com.neurosense.data.ContextEntry
import br.com.neurosense.data.DiaryEntry
import br.com.neurosense.data.DiaryStore
import br.com.neurosense.data.EntryKind
import br.com.neurosense.data.Store
import br.com.neurosense.data.SymptomStore
import br.com.neurosense.live.LiveBus
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate

// ---------------------------------------------------------------- remédio extra
/** Remédio tomado fora dos horários cadastrados (ex.: passou mal e tomou outro). Entra na linha do tempo e nos padrões. */
@Composable
fun ExtraMedPanel(entries: List<ContextEntry>, onRegisterSymptoms: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var why by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(false) }
    val startOfDay = LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli()
    val today = entries.filter { it.kind == EntryKind.MED && it.at >= startOfDay }

    Panel {
        SectionLabel("Passei mal e tomei outro remédio", Red)
        Text("Para remédios fora dos horários acima. O app só registra: não indica remédio nem dose.",
            style = MaterialTheme.typography.bodyMedium, color = Muted)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(name, { name = it.take(60); saved = false }, label = { Text("Qual remédio e quanto (ex.: dipirona 500 mg)") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(why, { why = it.take(80); saved = false }, label = { Text("Por quê (opcional)") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        PrimaryButton(if (saved) "Registrado" else "Registrar que tomei agora", Blue, {
            if (name.isNotBlank()) {
                Store.addEntry(EntryKind.MED, name.trim() + if (why.isNotBlank()) " (${why.trim()})" else "")
                name = ""; why = ""; saved = true
            }
        })
        if (today.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("Extras de hoje", style = MaterialTheme.typography.titleMedium, color = Ink)
            today.forEach { e ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${time(Instant.ofEpochMilli(e.at))} · ${e.label}", style = MaterialTheme.typography.bodyLarge, color = Ink,
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = { Store.deleteEntry(e.id) }) { Text("Apagar", color = Red) }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = onRegisterSymptoms) { Text("Registrar também o que senti", color = Blue) }
    }
}

// ---------------------------------------------------------------- seu dia (ouvinte)
/**
 * "Seu dia": a pessoa conta como foi. O relato fica guardado no celular. Com o agente online ligado,
 * um ouvinte responde sem opinar e vai anotando o que aprende sobre ela (anotações visíveis e apagáveis).
 */
@Composable
fun DiaryPanel(onOpenAgent: () -> Unit) {
    val entries by DiaryStore.entries.collectAsState()
    val notes by DiaryStore.notes.collectAsState()
    val agent by AgentStore.state.collectAsState()
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(false) }
    var confirmNotes by remember { mutableStateOf(false) }
    val online = agent.enabled && (agent.claudeKey.isNotBlank() || agent.geminiKey.isNotBlank())

    Panel {
        SectionLabel("Como foi o seu dia?", Teal)
        Text("Escreva do seu jeito, sem pressa. Ninguém vai julgar.", style = MaterialTheme.typography.bodyMedium, color = Muted)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(text, { text = it.take(4000) }, minLines = 6, modifier = Modifier.fillMaxWidth(),
            label = { Text("O que aconteceu, o que você sentiu, o que te ajudou…") })
        DictateButton { spoken -> text = appendDictation(text, spoken).take(4000) }
        if (listening) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.height(22.dp).width(22.dp), strokeWidth = 2.dp, color = Teal)
                Spacer(Modifier.width(10.dp))
                Text("Guardado. O ouvinte está lendo…", style = MaterialTheme.typography.bodyMedium, color = Ink)
            }
        } else {
            PrimaryButton("Guardar meu dia", Teal, {
                val told = text.trim()
                if (told.isNotEmpty()) {
                    val entry = DiaryEntry(System.currentTimeMillis(), told)
                    val before = entries.takeLast(ListenerConfig.RECENT).map { it.text to it.reply }
                    DiaryStore.add(entry)
                    text = ""; problem = ""; saved = true
                    if (online) {
                        listening = true
                        scope.launch {
                            val (reply, newNotes) = runCatching { AgentRunner.listen(told, notes, before) }
                                .getOrElse { br.com.neurosense.agent.Reply("Não foi possível falar com o ouvinte agora.", false) to null }
                            if (reply.ok) DiaryStore.setReply(entry.at, reply.text) else problem = reply.text
                            newNotes?.let { DiaryStore.setNotes(it) }
                            listening = false
                        }
                    }
                }
            })
        }
        if (problem.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text("Seu relato foi guardado. $problem", style = MaterialTheme.typography.bodyMedium, color = RedDeep)
        } else if (saved && !listening && text.isEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text("Seu relato foi guardado.", style = MaterialTheme.typography.bodyMedium, color = Teal)
        }
        Spacer(Modifier.height(8.dp))
        if (online) {
            Text("O ouvinte só escuta e registra: não dá opinião, não faz diagnóstico e não fala de remédio. " +
                "Não é psicólogo. O que você escreve aqui é enviado ao serviço de IA do agente.",
                style = MaterialTheme.typography.bodyMedium, color = Muted)
        } else {
            Text("Seu relato fica guardado só neste celular. Com o agente online ligado, um ouvinte responde com calma, " +
                "sem opinar, e vai conhecendo você aos poucos.", style = MaterialTheme.typography.bodyMedium, color = Muted)
            TextButton(onClick = onOpenAgent) { Text("Abrir o agente online", color = Blue) }
        }
    }

    if (notes.isNotBlank()) {
        Panel {
            SectionLabel("O que o ouvinte anotou sobre você", Blue)
            Spacer(Modifier.height(6.dp))
            SelectionContainer { Text(notes, style = MaterialTheme.typography.bodyLarge, color = Ink) }
            Text("Essas anotações vão junto nos próximos relatos, para ele se lembrar de você.",
                style = MaterialTheme.typography.bodyMedium, color = Muted)
            TextButton(onClick = { confirmNotes = true }) { Text("Apagar anotações", color = Red) }
        }
    }

    if (entries.isNotEmpty()) {
        Panel {
            SectionLabel("Seus relatos", Muted)
            entries.asReversed().take(30).forEachIndexed { i, e ->
                if (i > 0) HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Hairline)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(dateTime(e.at), style = MaterialTheme.typography.labelMedium, color = Muted, modifier = Modifier.weight(1f))
                    TextButton(onClick = { DiaryStore.delete(e.at) }) { Text("Apagar", color = Red) }
                }
                SelectionContainer { Text(e.text, style = MaterialTheme.typography.bodyLarge, color = Ink) }
                if (e.reply.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Notice(BlueSoft, e.reply)
                }
            }
        }
    }

    if (confirmNotes) {
        AlertDialog(
            onDismissRequest = { confirmNotes = false },
            containerColor = Color.White,
            title = { Text("Apagar as anotações?") },
            text = { Text("O ouvinte volta a não saber nada sobre você. Seus relatos continuam guardados.") },
            confirmButton = { TextButton(onClick = { DiaryStore.setNotes(""); confirmNotes = false }) { Text("Apagar", color = Red) } },
            dismissButton = { TextButton(onClick = { confirmNotes = false }) { Text("Cancelar", color = Blue) } },
        )
    }
}

// ---------------------------------------------------------------- segundo plano
private fun ignoringBatteryLimits(context: Context) =
    context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

private val XIAOMI = Build.MANUFACTURER.lowercase() in setOf("xiaomi", "poco", "redmi")

/**
 * Celulares (os Xiaomi/POCO em especial) fecham apps em segundo plano para poupar bateria. Fechado, o app
 * não recebe as leituras do relógio nem dispara o lembrete de remédio na hora. Este painel leva às duas liberações.
 */
@Composable
fun BackgroundPanel() {
    val context = LocalContext.current
    var free by remember { mutableStateOf(ignoringBatteryLimits(context)) }
    LifecycleResumeEffect(Unit) {
        free = ignoringBatteryLimits(context)
        onPauseOrDispose { }
    }
    fun open(vararg intents: Intent) {
        intents.firstOrNull { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess }
    }
    val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))

    Panel {
        SectionLabel("Funcionar com a tela fechada", if (free) Teal else Red)
        Text(
            if (free) "Economia de bateria liberada: o celular não deve fechar o NeuroSense."
            else "O celular pode fechar o NeuroSense para poupar bateria. Fechado, ele não recebe as leituras do relógio " +
                "e o lembrete de remédio pode atrasar.",
            style = MaterialTheme.typography.bodyMedium, color = Ink,
        )
        if (!free) {
            Spacer(Modifier.height(8.dp))
            PrimaryButton("Liberar da economia de bateria", Blue, {
                open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")),
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), appDetails)
            })
        }
        if (XIAOMI) {
            Spacer(Modifier.height(8.dp))
            Text("Neste celular (Xiaomi/POCO) também é preciso ligar o \"Início automático\" do NeuroSense e deixar a " +
                "economia de bateria dele em \"Sem restrições\".", style = MaterialTheme.typography.bodyMedium, color = Muted)
            TextButton(onClick = {
                open(Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
                    appDetails)
            }) { Text("Abrir Início automático", color = Blue) }
            TextButton(onClick = { open(appDetails) }) { Text("Abrir as configurações do app", color = Blue) }
        }
    }
}

// ---------------------------------------------------------------- configurações
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsPanel(hcConnected: Boolean, anyGranted: Boolean, onConnect: () -> Unit, onOpenAgent: () -> Unit, onOpenProfile: () -> Unit) {
    val simulated by LiveBus.simulated.collectAsState()
    val custom by SymptomStore.custom.collectAsState()
    val agent by AgentStore.state.collectAsState()

    AccountPanel()
    Panel {
        SectionLabel("Aviso de sinais coincidindo", Red)
        Spacer(Modifier.height(6.dp))
        AlarmModeRow()
    }
    BackgroundPanel()
    Panel {
        SectionLabel("Seus dados", Blue)
        Spacer(Modifier.height(6.dp))
        PrimaryButton("Editar nome, idade, peso e altura", Blue, onOpenProfile)
    }
    Panel {
        SectionLabel("Relógio e Health Connect", Teal)
        Text(
            when {
                hcConnected -> "Health Connect conectado: sono, passos, oxigenação e batimentos do Samsung Health."
                anyGranted -> "Health Connect conectado em parte. Faltam permissões."
                else -> "Health Connect não conectado."
            },
            style = MaterialTheme.typography.bodyMedium, color = Ink,
        )
        if (!hcConnected) {
            Spacer(Modifier.height(8.dp))
            PrimaryButton(if (anyGranted) "Liberar dados que faltam" else "Conectar Health Connect", Teal, onConnect)
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Simulação da tela ao vivo", style = MaterialTheme.typography.titleMedium, color = Ink)
                Text("Números de exemplo, nunca gravados.", style = MaterialTheme.typography.bodyMedium, color = Muted)
            }
            Switch(checked = simulated, onCheckedChange = { LiveBus.setDemo(it) })
        }
    }
    Panel {
        SectionLabel("Agente online", if (agent.enabled) Teal else Muted)
        Text(if (agent.enabled) "Ligado." else "Desligado: nada sai do celular.", style = MaterialTheme.typography.bodyMedium, color = Ink)
        TextButton(onClick = onOpenAgent) { Text("Abrir o agente online", color = Blue) }
    }
    if (custom.isNotEmpty()) {
        Panel {
            SectionLabel("Sintomas que você criou", Muted)
            Text("Toque para tirar da lista (os registros antigos não mudam).", style = MaterialTheme.typography.bodyMedium, color = Muted)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                custom.forEach { s -> Chip("$s  ×", false, { SymptomStore.remove(s) }, color = Red) }
            }
        }
    }
}
