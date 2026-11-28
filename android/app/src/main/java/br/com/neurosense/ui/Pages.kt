package br.com.neurosense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import br.com.neurosense.agent.AgentConfig
import br.com.neurosense.agent.AgentRunner
import br.com.neurosense.agent.AgentStore
import br.com.neurosense.data.Profile
import br.com.neurosense.data.ProfileStore
import kotlinx.coroutines.launch

/** Cabeçalho das páginas abertas pelas caixinhas. */
@Composable
fun PageHeader(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar", tint = Blue) }
        Spacer(Modifier.width(4.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium, color = Ink)
    }
}

// ---------------------------------------------------------------- alimentação
/** O que a pessoa come normalmente. Os registros do dia ficam logo abaixo (painel de contexto). */
@Composable
fun UsualFoodPanel() {
    val profile by ProfileStore.profile.collectAsState()
    var diet by remember { mutableStateOf(profile.diet) }
    Panel {
        SectionLabel("O que você come normalmente", Amber)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            diet, { diet = it.take(1500) }, minLines = 4, modifier = Modifier.fillMaxWidth(),
            label = { Text("Ex.: café com pão de manhã, almoço com arroz e feijão, pouco açúcar…") },
        )
        Spacer(Modifier.height(6.dp))
        Text("Serve de referência para comparar com o que você registra em cada dia e, se você ativar, para o agente online.",
            style = MaterialTheme.typography.bodyMedium, color = Muted)
        Spacer(Modifier.height(10.dp))
        PrimaryButton(if (diet.trim() == profile.diet) "Salvo" else "Salvar", Blue, { ProfileStore.save(profile.copy(diet = diet.trim())) })
    }
}

// ---------------------------------------------------------------- rotina
private fun cleanTime(s: String): String {
    val d = s.filter(Char::isDigit).take(4)
    return if (d.length <= 2) d else d.dropLast(2) + ":" + d.takeLast(2)
}

private fun validTime(s: String) = s.isBlank() || runCatching { java.time.LocalTime.parse(if (s.length == 4) "0$s" else s) }.isSuccess

/** Horários habituais e o que a pessoa costuma fazer. */
@Composable
fun RoutinePanel() {
    val saved by ProfileStore.profile.collectAsState()
    var p by remember { mutableStateOf(saved) }
    val fields: List<Triple<String, String, (String) -> Profile>> = listOf(
        Triple("Acordar", p.wake) { v -> p.copy(wake = v) },
        Triple("Café da manhã", p.breakfast) { v -> p.copy(breakfast = v) },
        Triple("Almoço", p.lunch) { v -> p.copy(lunch = v) },
        Triple("Jantar", p.dinner) { v -> p.copy(dinner = v) },
        Triple("Dormir", p.bed) { v -> p.copy(bed = v) },
    )
    val allValid = fields.all { validTime(it.second) }

    Panel {
        SectionLabel("Seus horários habituais", Teal)
        Text("Digite só os números: 0730 vira 07:30. Deixe em branco o que não quiser informar.",
            style = MaterialTheme.typography.bodyMedium, color = Muted)
        Spacer(Modifier.height(8.dp))
        fields.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { (label, value, update) ->
                    OutlinedTextField(
                        value, { p = update(cleanTime(it)) }, label = { Text(label) }, singleLine = true,
                        isError = !validTime(value),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f).padding(bottom = 8.dp),
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        OutlinedTextField(p.work, { p = p.copy(work = it.take(120)) }, label = { Text("Trabalho ou estudo (dias e horários)") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
    }
    Panel {
        SectionLabel("O que você faz normalmente", Teal)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            p.usualDay, { p = p.copy(usualDay = it.take(1500)) }, minLines = 4, modifier = Modifier.fillMaxWidth(),
            label = { Text("Ex.: ônibus cheio de manhã, academia 3x por semana, tela até tarde…") },
        )
        Spacer(Modifier.height(10.dp))
        fun normalized(q: Profile) = q.copy(
            wake = pad(q.wake), breakfast = pad(q.breakfast), lunch = pad(q.lunch), dinner = pad(q.dinner), bed = pad(q.bed),
            work = q.work.trim(), usualDay = q.usualDay.trim(),
        )
        if (!allValid) Text("Há um horário inválido (use de 00:00 a 23:59).", style = MaterialTheme.typography.bodyMedium, color = RedDeep)
        PrimaryButton(if (normalized(p) == saved) "Salvo" else "Salvar rotina", Blue, {
            if (allValid) { val n = normalized(p).copy(name = saved.name, birthYear = saved.birthYear, weightKg = saved.weightKg,
                heightCm = saved.heightCm, diet = saved.diet); ProfileStore.save(n); p = n }
        })
    }
}

private fun pad(s: String) = if (s.length == 4) "0$s" else s

// ---------------------------------------------------------------- agente online
/**
 * Agente online opcional. Vem desligado. Ligado, envia um resumo em texto (sem nome e sem leituras brutas)
 * ao Claude e ao Gemini, mostra as duas análises e o cruzamento entre elas, e guarda a conclusão para a próxima vez.
 */
@Composable
fun AgentPanel(summary: () -> String) {
    val state by AgentStore.state.collectAsState()
    val scope = rememberCoroutineScope()
    var consent by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<String?>(null) }
    var confirmWipe by remember { mutableStateOf(false) }
    var claudeKey by remember { mutableStateOf(state.claudeKey) }
    var geminiKey by remember { mutableStateOf(state.geminiKey) }
    var geminiModel by remember { mutableStateOf(state.geminiModel) }

    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                SectionLabel("Agente online", if (state.enabled) Teal else Muted)
                Text(if (state.enabled) "Ligado" else "Desligado", style = MaterialTheme.typography.titleLarge, color = Ink)
            }
            Switch(checked = state.enabled, onCheckedChange = { on ->
                if (on) consent = true else AgentStore.save(state.copy(enabled = false))
            })
        }
        Spacer(Modifier.height(8.dp))
        Text("Com ele ligado, o Claude (Anthropic) e o Gemini (Google) leem um resumo dos seus registros, cada um faz a " +
            "própria análise e depois elas são comparadas. A cada análise, a conclusão anterior vai junto, para o agente " +
            "acumular o que já observou sobre você.", style = MaterialTheme.typography.bodyMedium, color = Ink)
        Spacer(Modifier.height(6.dp))
        Text("Desligado, nada sai do celular. O app só envia quando você toca em \"Analisar agora\".",
            style = MaterialTheme.typography.bodyMedium, color = Muted)
    }

    if (state.enabled) {
        Panel {
            SectionLabel("Suas chaves de acesso", Blue)
            Text("O login do aplicativo do Claude ou do Gemini não funciona aqui: cada serviço exige uma chave de API " +
                "criada na sua conta (console.anthropic.com e aistudio.google.com). O uso é cobrado pelo serviço na sua conta. " +
                "Pode usar só uma das duas; o cruzamento precisa das duas.", style = MaterialTheme.typography.bodyMedium, color = Muted)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(claudeKey, { claudeKey = it.trim() }, label = { Text("Chave do Claude (sk-ant-…)") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(geminiKey, { geminiKey = it.trim() }, label = { Text("Chave do Gemini") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(geminiModel, { geminiModel = it.trim() }, label = { Text("Modelo do Gemini") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            Text("Claude usa o modelo ${AgentConfig.CLAUDE_MODEL}. As chaves ficam só neste celular.",
                style = MaterialTheme.typography.bodyMedium, color = Muted)
            Spacer(Modifier.height(10.dp))
            val dirty = claudeKey != state.claudeKey || geminiKey != state.geminiKey || geminiModel != state.geminiModel
            PrimaryButton(if (dirty) "Salvar chaves" else "Chaves salvas", Blue, {
                AgentStore.save(state.copy(claudeKey = claudeKey, geminiKey = geminiKey, geminiModel = geminiModel.ifBlank { AgentConfig.GEMINI_MODEL }))
            })
        }

        Panel {
            SectionLabel("Análise", Teal)
            val hasKey = state.claudeKey.isNotBlank() || state.geminiKey.isNotBlank()
            if (!hasKey) Text("Salve pelo menos uma chave para analisar.", style = MaterialTheme.typography.bodyMedium, color = Ink)
            TextButton(onClick = { preview = summary() }) { Text("Ver o que será enviado", color = Blue) }
            if (running) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.height(22.dp).width(22.dp), strokeWidth = 2.dp, color = Teal)
                    Spacer(Modifier.width(10.dp))
                    Text("Analisando… pode levar alguns minutos.", style = MaterialTheme.typography.bodyMedium, color = Ink)
                }
            } else if (hasKey) {
                PrimaryButton("Analisar agora", Teal, {
                    running = true
                    scope.launch {
                        runCatching { AgentRunner.run(summary()) }
                        running = false
                    }
                })
            }
            if (state.lastAt > 0) {
                Spacer(Modifier.height(6.dp))
                Text("Última análise: ${dateTime(state.lastAt)}", style = MaterialTheme.typography.bodyMedium, color = Muted)
            }
        }

        if (state.cross.isNotBlank()) AnswerPanel("Cruzamento das duas análises", state.cross, Teal)
        if (state.claude.isNotBlank()) AnswerPanel("Claude", state.claude, Blue)
        if (state.gemini.isNotBlank()) AnswerPanel("Gemini", state.gemini, Sky)
        if (state.lastAt > 0) {
            Notice(AmberSoft, "São hipóteses geradas por inteligência artificial a partir de poucos dados. Podem estar erradas. " +
                "Não mude remédio nem rotina de tratamento por causa delas: leve ao seu médico.")
        }
        TextButton(onClick = { confirmWipe = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Desligar e apagar chaves, respostas e o que o agente aprendeu", color = Red)
        }
    }

    if (consent) {
        AlertDialog(
            onDismissRequest = { consent = false },
            containerColor = Color.White,
            title = { Text("Ligar o agente online?") },
            text = {
                Text("Ao analisar, o app envia pela internet à Anthropic (Claude) e ao Google (Gemini):\n\n" +
                    "• idade, IMC e batimento de repouso\n• nomes dos remédios e dias com dose esquecida\n" +
                    "• sua rotina e o que você costuma comer\n• episódios dos últimos 60 dias, com sintomas, horários, lugares e anotações\n" +
                    "• padrões calculados e registros de comida, hábitos e remédios extras\n• o que você escrever em \"Seu dia\", quando guardar um relato\n\n" +
                    "Não envia seu nome nem as leituras brutas do relógio. São dados de saúde: depois de enviados, ficam " +
                    "sujeitos às regras de cada empresa. Você pode ver o texto exato antes de cada envio e desligar quando quiser.")
            },
            confirmButton = { TextButton(onClick = { AgentStore.save(state.copy(enabled = true)); consent = false }) { Text("Ligar", color = Blue) } },
            dismissButton = { TextButton(onClick = { consent = false }) { Text("Agora não", color = Muted) } },
        )
    }
    preview?.let { text ->
        AlertDialog(
            onDismissRequest = { preview = null },
            containerColor = Color.White,
            title = { Text("O que será enviado") },
            text = {
                Column(Modifier.height(420.dp).verticalScroll(rememberScrollState())) {
                    SelectionContainer { Text(text, style = MaterialTheme.typography.bodyMedium, color = Ink) }
                }
            },
            confirmButton = { TextButton(onClick = { preview = null }) { Text("Fechar", color = Blue) } },
        )
    }
    if (confirmWipe) {
        AlertDialog(
            onDismissRequest = { confirmWipe = false },
            containerColor = Color.White,
            title = { Text("Apagar tudo do agente?") },
            text = { Text("As chaves, as respostas e as conclusões guardadas neste celular serão apagadas. O que já foi enviado às empresas não é apagado por aqui.") },
            confirmButton = {
                TextButton(onClick = { AgentStore.wipe(); claudeKey = ""; geminiKey = ""; geminiModel = AgentConfig.GEMINI_MODEL; confirmWipe = false }) {
                    Text("Apagar", color = Red)
                }
            },
            dismissButton = { TextButton(onClick = { confirmWipe = false }) { Text("Cancelar", color = Blue) } },
        )
    }
}

@Composable
private fun AnswerPanel(title: String, text: String, color: Color) {
    Panel {
        SectionLabel(title, color)
        Spacer(Modifier.height(8.dp))
        SelectionContainer { Text(text, style = MaterialTheme.typography.bodyLarge, color = Ink) }
    }
}
