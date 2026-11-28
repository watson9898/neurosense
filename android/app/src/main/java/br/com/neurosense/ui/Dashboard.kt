package br.com.neurosense.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Brush
import br.com.neurosense.agent.AgentStore
import br.com.neurosense.agent.AgentSummary
import br.com.neurosense.data.CorrelationConfig
import br.com.neurosense.data.Evidence
import br.com.neurosense.data.ProfileStore
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import br.com.neurosense.data.CorrelationEngine
import br.com.neurosense.data.DoseLog
import br.com.neurosense.data.Episode
import br.com.neurosense.data.Medication
import br.com.neurosense.data.StabilityEngine
import br.com.neurosense.data.StabilityLevel
import br.com.neurosense.data.Store
import br.com.neurosense.health.HealthRepo
import br.com.neurosense.health.Sample
import br.com.neurosense.health.SleepInfo
import br.com.neurosense.live.Insights
import br.com.neurosense.live.InsightsRepo
import br.com.neurosense.live.LiveBus
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** O que vem do Health Connect (Samsung Health): complementa as leituras diretas do relógio. */
private class Snapshot(
    val lastHr: Sample?,
    val resting: Sample?,
    val hrv: Sample?,
    val spo2: Sample?,
    val steps: Long?,
    val sleep: SleepInfo?,
)

/**
 * Tela inicial única: leituras ao vivo, linha do tempo de hoje, remédios, contexto,
 * padrões observados, estabilidade de 14 dias e registros.
 */
@Composable
fun Dashboard(
    health: HealthRepo,
    granted: Set<String>,
    refreshTick: Int,
    notificationsAllowed: Boolean,
    onConnect: () -> Unit,
    onAllowNotifications: () -> Unit,
    onRegister: () -> Unit,
    onOpenEpisode: (Episode) -> Unit,
    onMedsChanged: (added: Medication?, removed: Medication?) -> Unit,
) {
    val episodes by Store.episodes.collectAsState()
    val entries by Store.entries.collectAsState()
    val meds by Store.meds.collectAsState()
    val doses by Store.doses.collectAsState()
    val baseline by LiveBus.baseline.collectAsState()
    val simulated by LiveBus.simulated.collectAsState()
    val connected = granted.containsAll(health.permissions)
    val canReadHr = HealthPermission.getReadPermission(HeartRateRecord::class) in granted
    val canReadSleep = HealthPermission.getReadPermission(SleepSessionRecord::class) in granted
    var manual by remember { mutableIntStateOf(0) }
    var snap by remember { mutableStateOf<Snapshot?>(null) }
    var insights by remember { mutableStateOf<Insights?>(null) }
    // relê o histórico a cada minuto (as leituras ao vivo não passam por aqui)
    val minuteTick by produceState(0L) {
        while (true) { value = System.currentTimeMillis() / 60_000; delay(20_000) }
    }

    LaunchedEffect(granted, refreshTick, manual) {
        if (granted.isEmpty()) { snap = null; return@LaunchedEffect }
        val now = Instant.now()
        val midnight = LocalDate.now().atStartOfDay(zone).toInstant()
        val s = Snapshot(
            lastHr = runCatching { health.heartRate(now.minus(Duration.ofHours(24)), now).lastOrNull() }.getOrNull(),
            resting = runCatching { health.restingHeartRate(now.minus(Duration.ofDays(3)), now).lastOrNull() }.getOrNull(),
            hrv = runCatching { health.hrv(now.minus(Duration.ofDays(3)), now).lastOrNull() }.getOrNull(),
            spo2 = runCatching { health.spo2(now.minus(Duration.ofDays(3)), now).lastOrNull() }.getOrNull(),
            steps = runCatching { health.steps(midnight, now) }.getOrNull(),
            sleep = runCatching { health.sleep(now.minus(Duration.ofHours(36)), now).lastOrNull() }.getOrNull(),
        )
        snap = s
        // o repouso do Health Connect serve de referência enquanto o app aprende o seu normal
        if (s.resting != null && LiveBus.hcResting != s.resting.value) {
            LiveBus.hcResting = s.resting.value
            LiveBus.refreshBaseline()
        }
    }

    LaunchedEffect(granted, refreshTick, manual, minuteTick, episodes, entries, meds, doses, baseline) {
        if (manual > 0) InsightsRepo.invalidate()
        insights = runCatching {
            InsightsRepo.load(if (canReadHr) health else null, canReadSleep, baseline, episodes, entries, meds, doses)
        }.getOrNull() ?: insights
    }

    // os últimos 30 min se parecem com o que veio antes dos episódios?
    val resembles = insights?.let { ins ->
        val sig = ins.signatures[""] ?: return@let 0
        val nowMs = System.currentTimeMillis()
        val current = ins.series.mean(nowMs - 30 * 60_000, nowMs, 5) { it.stress } ?: return@let 0
        if (CorrelationEngine.resembles(current, sig)) sig.n else 0
    } ?: 0

    // resumos para as caixinhas
    val stability = remember(insights, episodes) {
        when (StabilityEngine.evaluate(LocalDate.now(), insights?.dailyHr.orEmpty(), insights?.dailyStress.orEmpty(), episodes, zone).level) {
            StabilityLevel.COLLECTING -> "Coletando"
            StabilityLevel.STABLE -> "Estável"
            StabilityLevel.ATTENTION -> "Atenção"
            StabilityLevel.UNSTABLE -> "Instável"
        }
    }
    val todayStress = insights?.today?.takeIf { it.isNotEmpty() && !simulated }?.let { list -> list.sumOf { it.stress } / list.size }?.toInt()
    val patterns = insights?.findings?.get("")?.takeIf { episodes.size >= CorrelationConfig.MIN_EPISODES }
        ?.count { it.evidence != Evidence.WEAK }

    /** Texto enviado ao agente online (e mostrado em "Ver o que será enviado"). */
    fun agentSummary(): String {
        val today = LocalDate.now()
        val missed = (1L..30L).count { back ->
            val day = today.minusDays(back)
            val key = dayKey(day)
            val endOfDay = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            meds.filter { it.id < endOfDay }.any { m -> m.times.any { t -> doses.none { it.medId == m.id && it.day == key && it.time == t } } }
        }
        return AgentSummary.build(
            now = System.currentTimeMillis(), zone = zone, currentYear = today.year,
            profile = ProfileStore.profile.value, episodes = episodes, entries = entries, alerts = Store.alerts.value,
            findings = insights?.findings?.get("").orEmpty(), signature = insights?.signatures?.get(""),
            foodEffects = insights?.foodEffects.orEmpty(), medNames = meds.map { it.name }, missedDoseDays = missed,
            restingHr = baseline.takeIf { it.learned }?.rest?.toInt(), memory = AgentStore.state.value.memory,
        )
    }

    val aura by LiveBus.aura.collectAsState()
    var editProfile by remember { mutableStateOf(false) }
    if (editProfile) ProfileDialog(ProfileStore.profile.collectAsState().value) { editProfile = false }
    var page by rememberSaveable { mutableStateOf<HomePage?>(null) }
    BackHandler(enabled = page != null) { page = null }

    // fundo calmo: verde-água muito claro para lavanda muito claro
    val calm = Brush.verticalGradient(listOf(Color(0xFFE6F3F0), Color(0xFFEEF2FA)))
    val open = page
    if (open == null) {
        Column(
            Modifier
                .fillMaxSize()
                .background(calm)
                // a barra de status fica fora da rolagem: o conteúdo não passa por baixo do relógio do sistema
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Header(onRefresh = { manual++ })
            // linha de cima: batimentos ao vivo, perfil e configurações
            TopRow(hcLastBpm = snap?.lastHr?.value?.toInt(), onOpen = { page = it })
            if (aura.coinciding && !simulated) {
                Notice(RedSoft, "Sinais coincidindo agora: ${aura.active.joinToString(", ") { it.short }}. " +
                    "Se puder, pare e fique em um lugar seguro. Toque em Batimentos para ver os detalhes.")
            }
            PrimaryButton("Estou sentindo algo", Red, onRegister)
            SyncBar(hcConnected = granted.isNotEmpty())
            HomeGrid(
                hcSpo2 = snap?.spo2?.value?.toInt(),
                sleepMinutes = snap?.sleep?.duration?.toMinutes(),
                steps = snap?.steps,
                patterns = patterns,
                stability = stability,
                todayStress = todayStress,
                onOpen = { page = it },
            )
            Disclaimer()
            Spacer(Modifier.height(12.dp))
        }
    } else {
        Column(
            Modifier
                .fillMaxSize()
                .background(calm)
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            PageHeader(open.title) { page = null }
            when (open) {
                HomePage.FOOD -> { UsualFoodPanel(); ContextPanel(entries) }
                HomePage.ROUTINE -> RoutinePanel()
                HomePage.MEDS -> {
                    MedsPanel(notificationsAllowed, onAllowNotifications, onMedsChanged)
                    ExtraMedPanel(entries, onRegisterSymptoms = onRegister)
                }
                HomePage.BODY -> LivePanel(
                    hcConnected = connected,
                    anyGranted = granted.isNotEmpty(),
                    hcLast = snap?.lastHr,
                    hcHrv = snap?.hrv,
                    hcSpo2 = snap?.spo2,
                    resemblesEpisodes = resembles,
                    onConnect = onConnect,
                    onRegister = onRegister,
                )
                HomePage.DIARY -> DiaryPanel(onOpenAgent = { page = HomePage.AGENT })
                HomePage.SETTINGS -> SettingsPanel(
                    hcConnected = connected, anyGranted = granted.isNotEmpty(), onConnect = onConnect,
                    onOpenAgent = { page = HomePage.AGENT }, onOpenProfile = { editProfile = true },
                )
                HomePage.EPISODES -> {
                    PrimaryButton("Registrar o que estou sentindo", Red, onRegister)
                    RecentPanel(episodes, entries, onOpenEpisode)
                }
                HomePage.TODAY -> Panel {
                    SectionLabel("Hoje")
                    Text("Linha do tempo", style = MaterialTheme.typography.titleLarge, color = Ink)
                    Spacer(Modifier.height(6.dp))
                    TodayTimeline(if (simulated) emptyList() else insights?.today.orEmpty(), episodes, entries, baseline.rest)
                }
                HomePage.PATTERNS -> InsightsPanel(insights, episodes, entries)
                HomePage.STABILITY -> StabilityPanel(insights?.dailyHr.orEmpty(), insights?.dailyStress.orEmpty(), episodes)
                HomePage.AGENT -> AgentPanel(summary = { agentSummary() })
            }
            Disclaimer()
            Spacer(Modifier.height(12.dp))
        }
    }
}

// ---------------------------------------------------------------- cabeçalho
@Composable
private fun Header(onRefresh: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val profile by br.com.neurosense.data.ProfileStore.profile.collectAsState()
            Text(longToday(), style = MaterialTheme.typography.labelMedium, color = Red)
            Spacer(Modifier.height(4.dp))
            Text(if (profile.name.isBlank()) "Seu dia" else "Olá, ${profile.name.substringBefore(' ')}",
                style = MaterialTheme.typography.displaySmall, color = Ink, maxLines = 1)
        }
        IconButton(
            onClick = onRefresh,
            modifier = Modifier.size(44.dp).clip(CircleShape).background(Color.White).border(1.dp, Hairline, CircleShape),
        ) { Icon(Icons.Filled.Refresh, contentDescription = "Atualizar dados", tint = Blue) }
    }
}

// ---------------------------------------------------------------- remédios
@Composable
private fun MedsPanel(
    notificationsAllowed: Boolean,
    onAllowNotifications: () -> Unit,
    onMedsChanged: (Medication?, Medication?) -> Unit,
) {
    val meds by Store.meds.collectAsState()
    val doses by Store.doses.collectAsState()
    val haptic = LocalHapticFeedback.current
    val today = dayKey()
    val now = LocalTime.now()
    var managing by remember { mutableStateOf(false) }

    val slots = meds.flatMap { m -> m.times.map { t -> m to t } }.sortedBy { it.second }
    val takenCount = slots.count { (m, t) -> doses.any { it.medId == m.id && it.day == today && it.time == t } }

    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PillIcon()
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                SectionLabel("Remédios de hoje", Blue)
                Text(
                    if (slots.isEmpty()) "Nenhum cadastrado" else "$takenCount de ${slots.size} tomados",
                    style = MaterialTheme.typography.titleLarge, color = Ink,
                )
            }
            TextButton(onClick = { managing = true }) { Text(if (meds.isEmpty()) "Adicionar" else "Editar", color = Blue) }
        }

        if (slots.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            slots.forEachIndexed { i, (m, t) ->
                if (i > 0) HorizontalDivider(color = Hairline)
                val taken = doses.any { it.medId == m.id && it.day == today && it.time == t }
                val late = !taken && now.isAfter(LocalTime.parse(t).plusMinutes(30))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .pressable {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            Store.toggleDose(m.id, today, t)
                        }
                        .padding(vertical = 12.dp)
                        .semantics {
                            contentDescription = "${m.name} às $t, " + if (taken) "tomado" else if (late) "atrasado" else "pendente"
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t, style = MaterialTheme.typography.titleMedium, color = if (late) Red else Ink,
                        modifier = Modifier.width(64.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (m.dose.isBlank()) m.name else "${m.name} · ${m.dose}",
                            style = MaterialTheme.typography.bodyLarge, color = Ink, fontWeight = FontWeight.Medium)
                        Text(frequency(m) + adherence(m, doses), style = MaterialTheme.typography.bodyMedium, color = Muted)
                    }
                    DoseState(taken, late)
                }
            }
            val next = slots.firstOrNull { (m, t) ->
                LocalTime.parse(t).isAfter(now) && doses.none { it.medId == m.id && it.day == today && it.time == t }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                next?.let { (m, t) ->
                    val mins = ChronoUnit.MINUTES.between(now, LocalTime.parse(t))
                    "Próximo: ${m.name} às $t · em ${if (mins >= 60) "${mins / 60} h ${mins % 60} min" else "$mins min"}"
                } ?: if (takenCount == slots.size) "Tudo tomado hoje." else "Sem mais horários hoje.",
                style = MaterialTheme.typography.bodyMedium, color = Blue,
            )
            if (!notificationsAllowed) {
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(RedSoft)
                        .pressable(onClick = onAllowNotifications).padding(12.dp),
                ) {
                    Text("Ative as notificações para ser lembrado no horário de cada remédio.",
                        style = MaterialTheme.typography.bodyMedium, color = RedDeep)
                }
            } else {
                Text("Você será lembrado no horário de cada dose.", style = MaterialTheme.typography.bodyMedium, color = Muted)
            }
        }
    }

    if (managing) ManageMedsDialog(onDismiss = { managing = false }, onChanged = onMedsChanged)
}

@Composable
private fun DoseState(taken: Boolean, late: Boolean) {
    when {
        taken -> Box(Modifier.size(30.dp).clip(CircleShape).background(Blue), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        }
        late -> Box(Modifier.clip(RoundedCornerShape(10.dp)).background(RedSoft).padding(horizontal = 10.dp, vertical = 5.dp)) {
            Text("Atrasado", style = MaterialTheme.typography.labelMedium, color = Red)
        }
        else -> Box(Modifier.size(30.dp).clip(CircleShape).border(2.dp, Hairline, CircleShape))
    }
}

private fun frequency(m: Medication) = "${m.times.size}x ao dia"

private fun adherence(m: Medication, doses: List<DoseLog>): String {
    val created = dayKeyOf(m.id)
    val days = (1L..7L).map { dayKey(LocalDate.now().minusDays(it)) }.filter { it >= created }
    if (days.isEmpty()) return ""
    val taken = doses.count { it.medId == m.id && it.day in days }
    return " · ${days.size}d: $taken/${days.size * m.times.size}"
}

// ---------------------------------------------------------------- estabilidade
@Composable
private fun StabilityPanel(daily: Map<LocalDate, Double>, dailyStress: Map<LocalDate, Double>, episodes: List<Episode>) {
    val result = remember(daily, dailyStress, episodes) {
        StabilityEngine.evaluate(LocalDate.now(), daily, dailyStress, episodes, zone)
    }
    val (title, subtitle, color) = when (result.level) {
        StabilityLevel.STABLE -> Triple("Estável", "Seus sinais estão dentro do seu normal.", Blue)
        StabilityLevel.ATTENTION -> Triple("Atenção", "Um sinal saiu do seu normal nos últimos dias.", Amber)
        StabilityLevel.UNSTABLE -> Triple("Instável", "Vários sinais fora do seu normal. Vale conversar com seu médico.", Red)
        StabilityLevel.COLLECTING -> Triple("Aprendendo seu normal", "Use o relógio por cerca de 1 semana para o gráfico ganhar referência.", Muted)
    }
    Panel {
        SectionLabel("Últimos 14 dias")
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(10.dp))
            Text(title, style = MaterialTheme.typography.headlineMedium, color = Ink)
        }
        Spacer(Modifier.height(4.dp))
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Muted)

        if (result.reasons.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            result.reasons.forEach { r ->
                Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                    Text(if (r.ok) "✓" else "!", color = if (r.ok) Blue else Red, fontWeight = FontWeight.Bold,
                        modifier = Modifier.width(20.dp))
                    Text(r.text, style = MaterialTheme.typography.bodyMedium, color = Ink)
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        StabilityChart(daily, dailyStress, episodes)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Legend(Blue, "batimento médio")
            Spacer(Modifier.width(14.dp))
            Legend(Red, "episódio")
            Spacer(Modifier.width(14.dp))
            Legend(BlueSoft, "seu normal")
        }
        Text("Faixa inferior: tensão média do corpo em cada dia (mais escuro = maior).",
            style = MaterialTheme.typography.labelMedium, color = Muted, modifier = Modifier.padding(top = 4.dp))
    }
}

// ---------------------------------------------------------------- sono / passos / HRV
@Composable
private fun TilesRow(s: Snapshot) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Tile("Sono", s.sleep?.let { val m = it.duration.toMinutes(); "${m / 60}h${"%02d".format(m % 60)}" } ?: "--",
            Modifier.weight(1f))
        Tile("Passos", s.steps?.let { "%,d".format(it).replace(',', '.') } ?: "--", Modifier.weight(1f))
        Tile("Repouso", s.resting?.let { "${it.value.toInt()} bpm" } ?: "--", Modifier.weight(1f))
    }
}

@Composable
private fun Tile(label: String, value: String, modifier: Modifier) {
    Panel(modifier, padding = 16.dp) {
        SectionLabel(label)
        Spacer(Modifier.height(6.dp))
        Text(value, style = MaterialTheme.typography.titleLarge, color = Ink, maxLines = 1)
    }
}

// ---------------------------------------------------------------- registros
@Composable
private fun RecentPanel(episodes: List<Episode>, entries: List<br.com.neurosense.data.ContextEntry>, onOpen: (Episode) -> Unit) {
    val context = LocalContext.current
    var showAll by remember { mutableStateOf(false) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                SectionLabel("Registros")
                Text(if (episodes.isEmpty()) "Nenhum episódio" else "${episodes.size} episódio(s)",
                    style = MaterialTheme.typography.titleLarge, color = Ink)
            }
            if (episodes.isNotEmpty()) {
                IconButton(onClick = { shareText(context, "NeuroSense - episódios", episodesCsv(episodes, entries)) }) {
                    Icon(Icons.Filled.Share, contentDescription = "Compartilhar registros em CSV", tint = Blue)
                }
            }
        }
        val shown = if (showAll) episodes else episodes.take(4)
        shown.forEachIndexed { i, e ->
            if (i > 0) HorizontalDivider(color = Hairline)
            Row(
                Modifier.fillMaxWidth().pressable { onOpen(e) }.padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(if (e.intensity >= 4) Red else Blue))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(e.symptoms.joinToString(", "), style = MaterialTheme.typography.bodyLarge, color = Ink, maxLines = 1)
                    Text(
                        "${dateTime(e.startedAt)} · intensidade ${e.intensity}/5" + (e.hr?.let { " · $it bpm" } ?: ""),
                        style = MaterialTheme.typography.bodyMedium, color = Muted,
                    )
                }
                Text("›", fontSize = 22.sp, color = Muted)
            }
        }
        AnimatedVisibility(episodes.size > 4, enter = fadeIn(), exit = fadeOut()) {
            TextButton(onClick = { showAll = !showAll }) {
                Text(if (showAll) "Mostrar menos" else "Ver todos (${episodes.size})", color = Blue)
            }
        }
    }
}
