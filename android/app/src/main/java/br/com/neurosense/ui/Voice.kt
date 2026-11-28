package br.com.neurosense.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp

/**
 * Botão "Falar em vez de digitar": abre o ditado por voz do próprio celular (o mesmo do teclado) e devolve
 * o texto reconhecido. O áudio é tratado pelo serviço de voz do aparelho, não pelo NeuroSense.
 */
@Composable
fun DictateButton(label: String = "Falar em vez de digitar", onText: (String) -> Unit) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let(onText)
        }
    }
    TextButton(onClick = {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Pode falar")
        runCatching { launcher.launch(intent) }.onFailure {
            Toast.makeText(context, "Este celular não tem ditado por voz instalado.", Toast.LENGTH_LONG).show()
        }
    }) { Text(label, color = Blue, fontSize = 16.sp) }
}

/** Junta o trecho ditado ao que já estava escrito. */
fun appendDictation(current: String, spoken: String): String =
    if (current.isBlank()) spoken.replaceFirstChar { it.uppercase() } else current.trimEnd() + " " + spoken
