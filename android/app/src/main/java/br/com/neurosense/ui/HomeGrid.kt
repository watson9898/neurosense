package br.com.neurosense.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import br.com.neurosense.agent.AgentStore
import br.com.neurosense.data.DiaryStore
import br.com.neurosense.data.EntryKind
import br.com.neurosense.data.OFF_WRIST_INFO
import br.com.neurosense.data.Profile
import br.com.neurosense.data.ProfileEngine
import br.com.neurosense.data.ProfileStore
import br.com.neurosense.data.Store
import br.com.neurosense.live.LiveBus
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalTime

/** As páginas que as caixinhas abrem. */
enum class HomePage(val title: String) {
    FOOD("Alimentação"),
    ROUTINE("Rotina e horários"),
    MEDS("Remédios"),
    EPISODES("Episódios"),
    TODAY("Hoje"),
    PATTERNS("Padrões observados"),
    STABILITY("Últimos 14 dias"),
    AGENT("Agente online"),
    BODY("Seu corpo agora"),
    DIARY("Seu dia"),
    SETTINGS("Configurações"),
}

private const val LIVE_MS = 20_000L
private val ptBrGrid = java.util.Locale("pt", "BR")

/** Faixa fina logo abaixo de "Seu corpo agora": diz de onde vêm os dados das caixinhas e há quanto tempo. */
@Composable
fun SyncBar(hcConnected: Boolean) {
    val points by LiveBus.points.collectAsState()
    val simulated by LiveBus.simulated.collectAsState()
    val watchInfo by br.com.neurosense.live.WearLink.watchInfo.collectAsState()
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(1000); value = System.currentTimeMillis() }
    }
    val last = points.lastOrNull()
    val live = last != null && now - last.t < LIVE_MS
    val color by animateColorAsState(if (live) Teal else Muted, tween(500), label = "sync")
    val alpha = if (live) {
        val t = rememberInfiniteTransition(label = "sync")
        val a by t.animateFloat(1f, 0.3f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "dot")
        a
    } else 1f
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.7f))
            .border(1.dp, Hairline, RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(9.dp).graphicsLayer { this.alpha = alpha }.clip(CircleShape).background(color))
        Spacer(Modifier.width(8.dp))
        Text(
            when {
                simulated -> "Simulação ligada · as caixinhas usam seus registros reais"
                live && last != null -> "Sincronizado com o relógio · há ${(now - last.t).coerceAtLeast(0) / 1000} s"
                watchInfo == OFF_WRIST_INFO -> "Relógio fora do pulso · leitura pausada"
                hcConnected -> "Relógio sem sinal · usando Health Connect e seus registros"
                else -> "Relógio sem sinal · mostrando seus registros"
            },
            fontSize = 13.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Linha de cima da tela inicial: três quadrados. Batimentos (ao vivo, abre "Seu corpo agora"),
 * Perfil (nome, idade e altura; abre o cadastro) e Configurações (engrenagem).
 */
@Composable
fun TopRow(hcLastBpm: Int?, onOpen: (HomePage) -> Unit) {
    val profile by ProfileStore.profile.collectAsState()
    val points by LiveBus.points.collectAsState()
    val body by LiveBus.body.collectAsState()
    var editProfile by remember { mutableStateOf(false) }
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(1000); value = System.currentTimeMillis() }
    }
    val live = points.lastOrNull()?.let { now - it.t < LIVE_MS } == true
    val age = ProfileEngine.age(profile, LocalDate.now().year)
    val bpm = if (live) body.hr else hcLastBpm

    GridRow {
        DataTile(
            "Batimentos", if (live) levelColor(body.level) else Muted, bpm?.toString() ?: "--", "bpm",
            when {
                live -> body.level.label.lowercase()
                bpm != null -> "última leitura"
                else -> "sem relógio"
            },
            pulsing = live,
        ) { onOpen(HomePage.BODY) }
        DataTile(
            "Perfil", Blue, profile.name.substringBefore(' ').ifBlank { "Você" }, "",
            listOfNotNull(age?.let { "$it anos" }, profile.heightCm?.let { String.format(ptBrGrid, "%.2f m", it / 100) })
                .joinToString(" · ").ifEmpty { "cadastrar" },
        ) { editProfile = true }
        DataTile("Ajustes", Muted, "", "", "configurações", icon = Icons.Filled.Settings) { onOpen(HomePage.SETTINGS) }
    }
    if (editProfile) ProfileDialog(profile) { editProfile = false }
}

/**
 * O menu da tela inicial: quadrados em 3 colunas. Cada um mostra um resumo que se atualiza sozinho e,
 * ao toque, abre a página correspondente para ver, preencher e salvar.
 */
@Composable
fun HomeGrid(
    hcSpo2: Int?,
    sleepMinutes: Long?,
    steps: Long?,
    patterns: Int?,
    stability: String?,
    todayStress: Int?,
    onOpen: (HomePage) -> Unit,
) {
    val profile by ProfileStore.profile.collectAsState()
    val liveSpo2 by LiveBus.spo2.collectAsState()
    val meds by Store.meds.collectAsState()
    val doses by Store.doses.collectAsState()
    val episodes by Store.episodes.collectAsState()
    val entries by Store.entries.collectAsState()
    val agent by AgentStore.state.collectAsState()
    val diary by DiaryStore.entries.collectAsState()

    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(15_000); value = System.currentTimeMillis() }
    }
    val startOfDay = LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    val today = dayKey()
    val slots = meds.flatMap { m -> m.times.map { t -> m to t } }.sortedBy { it.second }
    val taken = slots.count { (m, t) -> doses.any { it.medId == m.id && it.day == today && it.time == t } }
    val nextDose = slots.firstOrNull { (m, t) ->
        doses.none { it.medId == m.id && it.day == today && it.time == t } &&
            runCatching { LocalTime.parse(t).isAfter(LocalTime.now().minusMinutes(30)) }.getOrDefault(false)
    }
    val extrasToday = entries.count { it.kind == EntryKind.MED && it.at >= startOfDay }
    val foodsToday = entries.count { it.kind == EntryKind.FOOD && it.at >= startOfDay }
    val week = episodes.count { now - it.startedAt < 7 * 86_400_000L }
    val toldToday = diary.any { it.at >= startOfDay }
    // próximo horário da rotina preenchida
    val nextRoutine = profile.schedule().mapNotNull { (k, v) -> runCatching { LocalTime.parse(v) }.getOrNull()?.let { k to it } }
        .sortedBy { it.second }.let { list -> list.firstOrNull { it.second.isAfter(LocalTime.now()) } ?: list.firstOrNull() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        GridRow {
            DataTile(
                "Remédios", Blue, if (slots.isEmpty()) "--" else "$taken/${slots.size}", "",
                when {
                    extrasToday > 0 -> "+$extrasToday extra hoje"
                    slots.isEmpty() -> "cadastrar"
                    nextDose != null -> "próximo ${nextDose.second}"
                    taken == slots.size -> "tudo tomado"
                    else -> "dose pendente"
                },
                progress = if (slots.isEmpty()) null else taken / slots.size.toFloat(),
            ) { onOpen(HomePage.MEDS) }
            DataTile(
                "Sintomas", Red, week.toString(), "em 7 dias",
                episodes.firstOrNull()?.let { "último " + dateTime(it.startedAt).take(5) } ?: "registrar",
            ) { onOpen(HomePage.EPISODES) }
            DataTile(
                "Seu dia", Teal, if (toldToday) "Contado" else "Contar", "",
                if (diary.isEmpty()) "o ouvinte escuta" else "${diary.size} relatos",
                pulsing = !toldToday,
            ) { onOpen(HomePage.DIARY) }
        }
        GridRow {
            DataTile(
                "Alimentação", Amber, foodsToday.toString(), "hoje",
                if (profile.diet.isBlank()) "preencher" else "habitual salvo",
            ) { onOpen(HomePage.FOOD) }
            DataTile(
                "Rotina", Teal, nextRoutine?.second?.toString() ?: "--", "",
                nextRoutine?.first?.lowercase() ?: "preencher",
            ) { onOpen(HomePage.ROUTINE) }
            DataTile(
                "Hoje", Sky, todayStress?.toString() ?: "--", if (todayStress != null) "tensão" else "",
                if (todayStress != null) "média do dia" else "linha do tempo",
                progress = todayStress?.let { it / 100f },
            ) { onOpen(HomePage.TODAY) }
        }
        GridRow {
            DataTile(
                "Padrões", BlueDeep, patterns?.toString() ?: "--", if (patterns == 1) "achado" else "achados",
                if (patterns == null) "3+ episódios" else "hipóteses",
            ) { onOpen(HomePage.PATTERNS) }
            DataTile("14 dias", Teal, stability ?: "--", "", "seu normal") { onOpen(HomePage.STABILITY) }
            DataTile(
                "Agente", if (agent.enabled) Teal else Muted, if (agent.enabled) "Ligado" else "Desligado", "",
                when {
                    !agent.enabled -> "Claude + Gemini"
                    agent.lastAt > 0 -> "análise " + dateTime(agent.lastAt).take(5)
                    else -> "analisar"
                },
                pulsing = agent.enabled,
            ) { onOpen(HomePage.AGENT) }
        }
        GridRow {
            val spo2 = liveSpo2 ?: hcSpo2
            DataTile("Oxigênio", Sky, spo2?.toString() ?: "--", "%", if (spo2 != null) "SpO₂" else "sem leitura") { onOpen(HomePage.BODY) }
            DataTile(
                "Sono", BlueDeep, sleepMinutes?.let { "${it / 60}h${"%02d".format(it % 60)}" } ?: "--", "",
                if (sleepMinutes != null) "última noite" else "conectar",
            ) { onOpen(HomePage.SETTINGS) }
            DataTile(
                "Passos", Teal, steps?.let { "%,d".format(it).replace(',', '.') } ?: "--", "",
                if (steps != null) "hoje" else "conectar",
            ) { onOpen(HomePage.SETTINGS) }
        }
    }
}

@Composable
private fun GridRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

/**
 * Um quadrado do menu (largura = altura). [progress] = barrinha 0–1; [pulsing] = ponto que pisca enquanto
 * algo está ativo; [icon] = desenho no lugar do número. O estado sempre vem escrito, nunca só na cor.
 */
@Composable
private fun RowScope.DataTile(
    label: String,
    accent: Color,
    value: String,
    unit: String,
    sub: String,
    progress: Float? = null,
    pulsing: Boolean = false,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    val color by animateColorAsState(accent, tween(500), label = "accent")
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier.weight(1f).aspectRatio(1f)
            .shadow(8.dp, shape, ambientColor = accent.copy(alpha = 0.18f), spotColor = accent.copy(alpha = 0.22f))
            .clip(shape)
            .background(Color.White).background(Brush.verticalGradient(listOf(Color.Transparent, accent.copy(alpha = 0.10f))))
            .border(1.dp, Color.White, shape)
            .pressable(onClick = onClick)
            .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = "$label: $value $unit, $sub" }
            .padding(horizontal = 11.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val alpha = if (pulsing) {
                val t = rememberInfiniteTransition(label = "live")
                val a by t.animateFloat(1f, 0.25f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "dot")
                a
            } else 1f
            Box(Modifier.size(9.dp).graphicsLayer { this.alpha = alpha }.clip(CircleShape).background(color))
            Spacer(Modifier.width(6.dp))
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.weight(1f))
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = Ink, modifier = Modifier.size(34.dp))
            Spacer(Modifier.height(4.dp))
        } else {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, fontSize = if (value.length > 7) 16.sp else if (value.length > 4) 20.sp else 26.sp, fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.02).em, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (unit.isNotEmpty()) Text(" $unit", fontSize = 11.sp, color = Muted, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 3.dp))
            }
        }
        Text(sub, fontSize = 12.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (progress != null) {
            val f by animateFloatAsState(progress.coerceIn(0f, 1f), tween(600), label = "bar")
            Spacer(Modifier.height(5.dp))
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Hairline)) {
                Box(Modifier.fillMaxWidth(f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(color))
            }
        }
    }
}

// ---------------------------------------------------------------- cadastro
@Composable
fun ProfileDialog(current: Profile, onClose: () -> Unit) {
    var name by remember { mutableStateOf(current.name) }
    var year by remember { mutableStateOf(current.birthYear?.toString().orEmpty()) }
    var weight by remember { mutableStateOf(current.weightKg?.let { dec1(it) }.orEmpty()) }
    var height by remember { mutableStateOf(current.heightCm?.toInt()?.toString().orEmpty()) }
    fun num(s: String) = s.trim().replace(',', '.').toDoubleOrNull()
    val draft = current.copy(
        name = name.trim(), birthYear = year.trim().toIntOrNull()?.takeIf { it in 1900..LocalDate.now().year },
        weightKg = num(weight)?.takeIf { it in 20.0..400.0 }, heightCm = num(height)?.takeIf { it in 80.0..260.0 },
    )
    val bmi = ProfileEngine.bmi(draft)

    AlertDialog(
        onDismissRequest = onClose,
        containerColor = Color.White,
        title = { Text("Seu cadastro") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("Nome") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(year, { year = it.filter(Char::isDigit).take(4) }, label = { Text("Ano de nascimento") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(weight, { weight = it.take(6) }, label = { Text("Peso (kg)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(height, { height = it.take(5) }, label = { Text("Altura (cm)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                Text(
                    if (bmi != null) "IMC: ${dec1(bmi)} (${ProfileEngine.bmiLabel(bmi)}, pela faixa geral da OMS para adultos)"
                    else "Com peso e altura o app calcula o IMC.",
                    style = MaterialTheme.typography.bodyMedium, color = Ink,
                )
                Text("Fica só neste celular. O nome nunca é enviado ao agente online.", style = MaterialTheme.typography.bodyMedium, color = Muted)
            }
        },
        confirmButton = { TextButton(onClick = { ProfileStore.save(draft); onClose() }) { Text("Salvar", color = Blue) } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancelar", color = Muted) } },
    )
}
