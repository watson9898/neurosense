package br.com.neurosense

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.core.content.ContextCompat
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.lifecycle.compose.LifecycleResumeEffect
import br.com.neurosense.auth.Auth
import br.com.neurosense.auth.AuthState
import br.com.neurosense.ble.WatchBle
import br.com.neurosense.ui.AuthScreen
import br.com.neurosense.data.Store
import br.com.neurosense.health.HealthRepo
import br.com.neurosense.live.Marks
import br.com.neurosense.live.WearLink
import br.com.neurosense.reminders.Reminders
import br.com.neurosense.ui.Dashboard
import br.com.neurosense.ui.EpisodeDetail
import br.com.neurosense.ui.EpisodeForm
import br.com.neurosense.ui.NeuroTheme
import br.com.neurosense.ui.Paper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Episódio a abrir para completar (vem da notificação "Momento marcado no relógio"). */
private val pendingEdit = MutableStateFlow(0L)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // fundo claro: ícones escuros na barra de status
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        Reminders.ensureChannel(this)
        Reminders.scheduleAll(this)
        if (savedInstanceState == null) readIntent(intent)
        setContent { NeuroTheme { Root() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readIntent(intent)
    }

    private fun readIntent(intent: Intent?) {
        val id = intent?.getLongExtra(Marks.EXTRA_EPISODE, 0L) ?: 0L
        if (id != 0L) pendingEdit.value = id
    }
}

private sealed interface Screen {
    data object Home : Screen
    data class Form(val editId: Long) : Screen
    data class Detail(val id: Long) : Screen
}

/** Porta do app: sem conta ou sem entrar, só a tela de cadastro/entrada. Lembretes e relógio seguem funcionando por trás. */
@Composable
private fun Root() {
    val auth by Auth.state.collectAsState()
    if (auth == AuthState.LOGGED_IN) App() else AuthScreen(auth)
}

@Composable
private fun App() {
    val context = LocalContext.current
    val health = remember { HealthRepo(context.applicationContext) }
    val scope = rememberCoroutineScope()

    var showForm by rememberSaveable { mutableStateOf(false) }
    var editId by rememberSaveable { mutableLongStateOf(0L) }
    var openEpisodeId by rememberSaveable { mutableLongStateOf(0L) }
    var granted by remember { mutableStateOf<Set<String>>(emptySet()) }
    var resumeTick by remember { mutableIntStateOf(0) }
    var notifAllowed by remember { mutableStateOf(notificationsAllowed(context)) }
    val hasHeartRate = HealthPermission.getReadPermission(HeartRateRecord::class) in granted

    val healthLauncher = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { result -> granted = result }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        notifAllowed = ok
    }

    // Relógio Bluetooth antigo (GS11 Mini), se estiver pareado. O Galaxy Watch chega pelo app Wear OS.
    val btLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) WatchBle.connect(context)
    }
    LaunchedEffect(Unit) {
        val need = Build.VERSION.SDK_INT >= 31 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        if (need) btLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) else WatchBle.connect(context)
    }

    // Pede a permissão de notificação uma vez, se houver remédio cadastrado.
    val meds by Store.meds.collectAsState()
    LaunchedEffect(meds.isNotEmpty()) {
        if (meds.isNotEmpty() && !notifAllowed && Build.VERSION.SDK_INT >= 33) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Ao voltar para o app: relê permissões, dados e se há relógio Wear OS conectado.
    LifecycleResumeEffect(Unit) {
        notifAllowed = notificationsAllowed(context)
        WearLink.refreshNodes(context)
        br.com.neurosense.live.AutoPlace.check(context)
        if (health.isAvailable()) {
            scope.launch {
                granted = runCatching { health.grantedPermissions() }.getOrElse { emptySet() }
                resumeTick++
            }
        }
        onPauseOrDispose { }
    }

    val episodes by Store.episodes.collectAsState()
    val pending by pendingEdit.collectAsState()
    LaunchedEffect(pending) {
        if (pending != 0L) {
            if (episodes.any { it.id == pending }) { editId = pending; showForm = true }
            pendingEdit.value = 0L
        }
    }

    val openEpisode = episodes.firstOrNull { it.id == openEpisodeId }
    val screen: Screen = when {
        showForm -> Screen.Form(editId)
        openEpisode != null -> Screen.Detail(openEpisode.id)
        else -> Screen.Home
    }
    val closeForm = { showForm = false; editId = 0L }

    BackHandler(enabled = screen != Screen.Home) {
        if (showForm) closeForm() else openEpisodeId = 0L
    }

    Box(Modifier.fillMaxSize().background(Paper)) {
        // entra e sai pelo mesmo lado (consistência espacial); mola sem quique
        AnimatedContent(
            targetState = screen,
            transitionSpec = {
                val forward = targetState != Screen.Home
                val spec = spring<IntOffset>(dampingRatio = 1f, stiffness = 400f)
                (slideInHorizontally(spec) { if (forward) it / 3 else -it / 3 } + fadeIn()) togetherWith
                    (slideOutHorizontally(spec) { if (forward) -it / 3 else it / 3 } + fadeOut())
            },
            label = "screen",
        ) { s ->
            when (s) {
                is Screen.Form -> EpisodeForm(editing = episodes.firstOrNull { it.id == s.editId }, onDone = closeForm)
                is Screen.Detail -> episodes.firstOrNull { it.id == s.id }?.let {
                    EpisodeDetail(
                        it, health, hasHeartRate,
                        onEdit = { editId = it.id; showForm = true },
                        onBack = { openEpisodeId = 0L },
                    )
                }
                Screen.Home -> Dashboard(
                    health = health,
                    granted = granted,
                    refreshTick = resumeTick,
                    notificationsAllowed = notifAllowed,
                    onConnect = { healthLauncher.launch(health.permissions) },
                    onAllowNotifications = {
                        if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    },
                    onRegister = { editId = 0L; showForm = true },
                    onOpenEpisode = { openEpisodeId = it.id },
                    onMedsChanged = { added, removed ->
                        added?.let { m -> m.times.forEach { t -> Reminders.schedule(context, m.id, t) } }
                        removed?.let { Reminders.cancel(context, it) }
                    },
                )
            }
        }
    }
}

private fun notificationsAllowed(context: android.content.Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
