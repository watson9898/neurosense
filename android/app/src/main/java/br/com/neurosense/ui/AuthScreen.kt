package br.com.neurosense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import br.com.neurosense.auth.Auth
import br.com.neurosense.auth.AuthResult
import br.com.neurosense.auth.AuthState
import kotlinx.coroutines.delay

/** Primeira tela do app: cadastro (celular sem conta) ou entrada (celular com conta). */
@Composable
fun AuthScreen(state: AuthState) {
    val context = LocalContext.current
    val registering = state == AuthState.NO_ACCOUNT
    var email by rememberSaveable { mutableStateOf(Auth.email) }
    // senhas só em memória: não vão para o estado salvo do Android
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var keep by rememberSaveable { mutableStateOf(true) }
    var show by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf("") }
    var forgot by rememberSaveable { mutableStateOf(false) }
    var lock by remember { mutableStateOf(Auth.lockedSeconds()) }

    // contagem regressiva do bloqueio por tentativas erradas
    LaunchedEffect(lock > 0) {
        while (lock > 0) { delay(1000); lock = Auth.lockedSeconds() }
    }

    Column(
        Modifier.fillMaxSize().background(Paper).safeDrawingPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Text("NeuroSense", style = MaterialTheme.typography.displaySmall, color = Ink)
        Text(
            if (registering) "Crie sua conta para começar" else "Entre para continuar",
            style = MaterialTheme.typography.titleLarge, color = Muted,
        )
        Panel {
            OutlinedTextField(
                email, { email = it; error = "" }, label = { Text("E-mail") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                password, { password = it; error = "" },
                label = { Text(if (registering) "Senha (mínimo 4 caracteres)" else "Senha") }, singleLine = true,
                visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(),
            )
            if (registering) {
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    confirm, { confirm = it; error = "" }, label = { Text("Repita a senha") }, singleLine = true,
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(show, { show = it })
                Text("Mostrar a senha", style = MaterialTheme.typography.bodyMedium, color = Ink)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(keep, { keep = it })
                Text("Continuar conectado neste celular", style = MaterialTheme.typography.bodyMedium, color = Ink)
            }
            val shown = if (lock > 0 && error.isBlank()) "Muitas tentativas erradas. Espere $lock s." else error
            if (shown.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(shown, style = MaterialTheme.typography.bodyMedium, color = RedDeep)
            }
            Spacer(Modifier.height(10.dp))
            PrimaryButton(
                if (registering) "Criar conta" else "Entrar", if (lock > 0) Muted else Blue,
                {
                    if (lock > 0) return@PrimaryButton
                    val r = if (registering) Auth.register(email, password, confirm, keep) else Auth.login(email, password, keep)
                    if (r is AuthResult.Error) { error = r.message; password = ""; confirm = ""; lock = Auth.lockedSeconds() }
                },
            )
            if (!registering) {
                TextButton(onClick = { forgot = true }, modifier = Modifier.fillMaxWidth()) { Text("Esqueci minha senha", color = Blue) }
            }
        }
        Text(
            if (registering)
                "Sua conta fica só neste celular. A senha não é guardada nem enviada: o app guarda apenas uma marca " +
                    "irreversível dela. Se você esquecer a senha, não há como recuperá-la, porque não existe servidor."
            else "Seus dados de saúde ficam neste celular e só abrem com a sua senha.",
            style = MaterialTheme.typography.bodyMedium, color = Muted,
        )
        Text(
            "O NeuroSense não faz diagnóstico e não substitui profissional de saúde.",
            style = MaterialTheme.typography.bodyMedium, color = Muted,
        )
    }

    if (forgot) {
        var typed by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { forgot = false },
            containerColor = Color.White,
            title = { Text("Esqueceu a senha?") },
            text = {
                Column {
                    Text(
                        "Como a conta fica só neste celular, a senha não pode ser recuperada. A única saída é apagar a conta " +
                            "e todos os dados do app (registros, remédios, diário, chaves) e criar um novo cadastro.\n\n" +
                            "Para confirmar, digite APAGAR:"
                    )
                    OutlinedTextField(typed, { typed = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { if (typed.trim().equals("APAGAR", ignoreCase = true)) Auth.wipeEverythingAndRestart(context) },
                ) { Text("Apagar tudo", color = Red) }
            },
            dismissButton = { TextButton(onClick = { forgot = false }) { Text("Cancelar", color = Muted) } },
        )
    }
}

/** Painel "Conta" nos Ajustes: e-mail, sair, trocar a senha e excluir a conta com todos os dados. */
@Composable
fun AccountPanel() {
    val context = LocalContext.current
    var changing by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    Panel {
        SectionLabel("Conta", Blue)
        Text(Auth.email, style = MaterialTheme.typography.titleMedium, color = Ink)
        Text("Conta guardada só neste celular.", style = MaterialTheme.typography.bodyMedium, color = Muted)
        Spacer(Modifier.height(8.dp))
        PrimaryButton("Sair da conta", Blue, { Auth.logout() })
        TextButton(onClick = { changing = true }, modifier = Modifier.fillMaxWidth()) { Text("Trocar a senha", color = Blue) }
        TextButton(onClick = { deleting = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Excluir conta e apagar todos os dados", color = Red)
        }
    }
    if (changing) {
        var old by remember { mutableStateOf("") }
        var new by remember { mutableStateOf("") }
        var again by remember { mutableStateOf("") }
        var err by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { changing = false },
            containerColor = Color.White,
            title = { Text("Trocar a senha") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(old, { old = it; err = "" }, label = { Text("Senha atual") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(new, { new = it; err = "" }, label = { Text("Senha nova") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(again, { again = it; err = "" }, label = { Text("Repita a senha nova") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    if (err.isNotBlank()) Text(err, style = MaterialTheme.typography.bodyMedium, color = RedDeep)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    when (val r = Auth.changePassword(old, new, again)) {
                        is AuthResult.Error -> err = r.message
                        AuthResult.Ok -> changing = false
                    }
                }) { Text("Salvar", color = Blue) }
            },
            dismissButton = { TextButton(onClick = { changing = false }) { Text("Cancelar", color = Muted) } },
        )
    }
    if (deleting) {
        var pw by remember { mutableStateOf("") }
        var err by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { deleting = false },
            containerColor = Color.White,
            title = { Text("Excluir conta e dados?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Apaga a conta e tudo que o app guardou neste celular: episódios, remédios, diário, leituras do " +
                            "relógio e chaves do agente. Não dá para desfazer. O que já foi enviado ao agente online " +
                            "(se você usou) fica com a Anthropic ou o Google, conforme as regras deles."
                    )
                    OutlinedTextField(pw, { pw = it; err = "" }, label = { Text("Digite sua senha para confirmar") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    if (err.isNotBlank()) Text(err, style = MaterialTheme.typography.bodyMedium, color = RedDeep)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (Auth.passwordIsRight(pw)) Auth.wipeEverythingAndRestart(context) else err = "Senha incorreta."
                }) { Text("Apagar tudo", color = Red) }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancelar", color = Muted) } },
        )
    }
}
