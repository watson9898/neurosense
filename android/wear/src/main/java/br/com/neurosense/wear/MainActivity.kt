package br.com.neurosense.wear

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.wear.compose.material.Text
import br.com.neurosense.data.AlarmMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val Red = Color(0xFFE5383B)
private val Blue = Color(0xFF6C9BF5)
private val Amber = Color(0xFFE9A04B)
private val Teal = Color(0xFF4FC3B8)
private val Soft = Color(0xFFB4BCD0)
private val Card = Color(0xFF1B2233)

private const val READ_HEART_RATE = "android.permission.health.READ_HEART_RATE"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { WatchApp() }
    }
}

/** No Wear OS 6 (Android 16) a permissão de batimentos mudou de nome. */
private fun heartPermission() = if (Build.VERSION.SDK_INT >= 36) READ_HEART_RATE else Manifest.permission.BODY_SENSORS

/** Suor (EDA) e temperatura da pele: opcionais; sem elas o app segue com batimento, movimento e tremor. */
private fun skinPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= 36) arrayOf(
    "com.samsung.android.hardware.sensormanager.permission.READ_ADDITIONAL_HEALTH_DATA",
    "android.permission.health.READ_SKIN_TEMPERATURE",
) else arrayOf(Manifest.permission.ACTIVITY_RECOGNITION)

private fun canReadHeart(context: Context) =
    ContextCompat.checkSelfPermission(context, heartPermission()) == PackageManager.PERMISSION_GRANTED

private fun levelColor(level: String) = when (level) {
    "CALM" -> Blue
    "BALANCED" -> Blue
    "ACTIVATED" -> Amber
    "HIGH" -> Red
    "MOVING" -> Teal
    else -> Soft
}

@Composable
private fun WatchApp() {
    val context = LocalContext.current
    val running by WatchState.running.collectAsState()
    val hr by WatchState.hr.collectAsState()
    val offBody by WatchState.offBody.collectAsState()
    val phoneOk by WatchState.phoneOk.collectAsState()
    val backlog by WatchState.backlog.collectAsState()
    val level by WatchState.level.collectAsState()
    val label by WatchState.label.collectAsState()
    val stress by WatchState.stress.collectAsState()
    val nextMed by WatchState.nextMed.collectAsState()
    val lastMark by WatchState.lastMarkAt.collectAsState()
    var allowed by remember { mutableStateOf(canReadHeart(context)) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        allowed = canReadHeart(context)
        if (allowed) SensorService.start(context)
    }
    fun askOrStart() {
        if (canReadHeart(context)) { allowed = true; SensorService.start(context) }
        else launcher.launch(arrayOf(heartPermission(), Manifest.permission.POST_NOTIFICATIONS) + skinPermissions())
    }
    val tremor by WatchState.tremor.collectAsState()
    val eda by WatchState.eda.collectAsState()
    val skin by WatchState.skin.collectAsState()
    val alertAt by WatchState.alertAt.collectAsState()
    val alertText by WatchState.alertText.collectAsState()
    var dismissedAt by remember { mutableStateOf(0L) }
    val mode by WatchState.mode.collectAsState()
    LaunchedEffect(Unit) { WatchState.mode.value = WatchPrefs.mode(context) }
    // abre já monitorando
    LaunchedEffect(Unit) { if (!running) askOrStart() }

    Column(
        Modifier.fillMaxSize().background(Color.Black).verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // aviso do celular: sinais coincidindo (fica 5 min ou até dispensar)
        if (alertAt > dismissedAt && System.currentTimeMillis() - alertAt < 5 * 60_000L) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Red).padding(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Sinais coincidindo", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(alertText, fontSize = 13.sp, color = Color.White, textAlign = TextAlign.Center)
                Text("Se puder, pare e fique em lugar seguro.", fontSize = 12.sp, color = Color.White, textAlign = TextAlign.Center)
            }
            BigButton("Estou bem", Card) { dismissedAt = alertAt }
        }

        Text(
            when {
                !allowed -> "Permita ler os batimentos"
                !running -> "Pausado"
                offBody -> "Fora do pulso · leitura pausada"
                phoneOk -> "Enviando ao celular"
                backlog > 0 -> "Sem celular · guardando e vigiando"
                else -> "Procurando o celular…"
            },
            fontSize = 12.sp, color = Soft, textAlign = TextAlign.Center,
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
            Heart(if (hr > 0) hr else 60, beating = running && hr > 0)
            Spacer(Modifier.width(6.dp))
            Text(if (hr > 0) "$hr" else "--", fontSize = 46.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text(" bpm", fontSize = 14.sp, color = Soft, modifier = Modifier.padding(top = 18.dp))
        }

        if (running && label.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(levelColor(level)))
                Spacer(Modifier.width(6.dp))
                Text(label + if (stress >= 0) " · $stress" else "", fontSize = 16.sp, color = Color.White)
            }
        }

        if (running) {
            val parts = listOfNotNull(
                if (!eda.isNaN()) "suor " + String.format(java.util.Locale("pt", "BR"), "%.2f", eda) else null,
                if (!skin.isNaN()) "pele " + String.format(java.util.Locale("pt", "BR"), "%.1f°", skin) else null,
                if (tremor >= 0) "tremor $tremor" else null,
            )
            if (parts.isNotEmpty()) Text(parts.joinToString(" · "), fontSize = 12.sp, color = Soft, textAlign = TextAlign.Center)
        }

        Spacer(Modifier.height(4.dp))
        BigButton("Senti algo", Red) {
            Link.mark(context)
            context.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE))
        }
        if (lastMark > 0) {
            val at = DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(lastMark).atZone(ZoneId.systemDefault()))
            Text("Marcado às $at. Detalhe no celular.", fontSize = 12.sp, color = Soft, textAlign = TextAlign.Center)
        }

        if (nextMed.isNotEmpty()) {
            Text("Remédio: $nextMed", fontSize = 13.sp, color = Color.White, textAlign = TextAlign.Center)
        }

        // modo do aviso: cada toque troca (som e vibração → só som → só vibração → silencioso)
        BigButton("Aviso: ${mode.label}", Card) {
            val next = AlarmMode.entries[(mode.ordinal + 1) % AlarmMode.entries.size]
            WatchPrefs.modeChangedAt = System.currentTimeMillis()
            WatchPrefs.setMode(context, next)
            Link.send(context, Link.PATH_MODE, next.name)
        }

        BigButton(if (running) "Pausar" else "Iniciar", Card) {
            if (running) SensorService.stop(context) else askOrStart()
        }
    }
}

@Composable
private fun BigButton(text: String, color: Color, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp)).background(color)
            .clickable(onClick = onClick).semantics { role = Role.Button },
        contentAlignment = Alignment.Center,
    ) { Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White) }
}

/** Coração que bate no ritmo do bpm lido. */
@Composable
private fun Heart(bpm: Int, beating: Boolean) {
    val period = 60_000 / bpm.coerceIn(40, 180)
    key(period, beating) {
        val t = rememberInfiniteTransition(label = "heart")
        val beat by t.animateFloat(
            1f, 1f,
            infiniteRepeatable(keyframes {
                durationMillis = period
                1f at 0
                1.16f at (period * 0.12f).toInt()
                1f at (period * 0.45f).toInt()
            }, RepeatMode.Restart),
            label = "beat",
        )
        Canvas(Modifier.size(34.dp)) {
            val w = size.width; val h = size.height
            val p = Path().apply {
                moveTo(w * 0.5f, h * 0.92f)
                cubicTo(w * 0.12f, h * 0.66f, -w * 0.02f, h * 0.36f, w * 0.18f, h * 0.17f)
                cubicTo(w * 0.33f, h * 0.03f, w * 0.47f, h * 0.12f, w * 0.5f, h * 0.27f)
                cubicTo(w * 0.53f, h * 0.12f, w * 0.67f, h * 0.03f, w * 0.82f, h * 0.17f)
                cubicTo(w * 1.02f, h * 0.36f, w * 0.88f, h * 0.66f, w * 0.5f, h * 0.92f)
                close()
            }
            scale(if (beating) beat else 1f, pivot = Offset(w / 2, h / 2)) { drawPath(p, if (beating) Red else Soft) }
        }
    }
}
