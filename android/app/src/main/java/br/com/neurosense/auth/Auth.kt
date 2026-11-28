package br.com.neurosense.auth

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Process
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import br.com.neurosense.data.Store
import br.com.neurosense.reminders.Reminders
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

/** Regras de e-mail e senha e o cálculo do hash. Funções puras, testadas sem o Android. */
object PasswordRules {
    const val MIN_LENGTH = 4
    const val ITERATIONS = 150_000
    private val EMAIL = Regex("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9\\-]+(\\.[A-Za-z0-9\\-]+)*\\.[A-Za-z]{2,}$")

    fun normalizeEmail(raw: String) = raw.trim().lowercase()

    /** Mensagem de erro em português, ou null se o e-mail serve. */
    fun emailError(raw: String): String? {
        val e = normalizeEmail(raw)
        return when {
            e.isEmpty() -> "Digite seu e-mail."
            e.length > 254 || !EMAIL.matches(e) -> "Esse e-mail não parece certo. Exemplo: nome@email.com"
            else -> null
        }
    }

    /**
     * Mensagem de erro em português, ou null se a senha serve. A regra é simples de propósito: o celular já fica
     * protegido pelo desbloqueio do aparelho, então a senha do app só pede [MIN_LENGTH] caracteres ou mais.
     */
    fun passwordError(p: String): String? = when {
        p.length < MIN_LENGTH -> "A senha precisa de pelo menos $MIN_LENGTH caracteres."
        p.length > 128 -> "A senha é longa demais (máximo 128 caracteres)."
        else -> null
    }

    fun hash(password: String, salt: ByteArray, iterations: Int = ITERATIONS): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, iterations, 256)).encoded

    fun newSalt(): ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }

    fun matches(password: String, salt: ByteArray, expected: ByteArray, iterations: Int = ITERATIONS): Boolean =
        MessageDigest.isEqual(hash(password, salt, iterations), expected)

    /** Espera, em segundos, depois de [fails] erros seguidos: 5 erros liberam 30 s; dobra a cada erro, até 15 min. */
    fun lockSeconds(fails: Int): Long =
        if (fails < 5) 0L else minOf(900L, 30L shl (fails - 5).coerceAtMost(10))
}

enum class AuthState { NO_ACCOUNT, LOGGED_OUT, LOGGED_IN }

sealed interface AuthResult {
    data object Ok : AuthResult
    data class Error(val message: String) : AuthResult
}

/**
 * Conta do aparelho. Fica só neste celular: e-mail, sal e hash da senha em arquivo privado do app.
 * A senha nunca é guardada nem enviada. Um celular tem uma conta; os dados do app são dessa conta.
 */
object Auth {
    private var prefs: SharedPreferences? = null
    private val _state = MutableStateFlow(AuthState.NO_ACCOUNT)
    val state: StateFlow<AuthState> = _state
    val email: String get() = prefs?.getString("email", "").orEmpty()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("conta", Context.MODE_PRIVATE)
        prefs = p
        _state.value = when {
            !p.contains("hash") -> AuthState.NO_ACCOUNT
            p.getBoolean("keep", false) && p.getBoolean("signedIn", false) -> AuthState.LOGGED_IN
            else -> AuthState.LOGGED_OUT
        }
    }

    fun register(emailRaw: String, password: String, confirm: String, keep: Boolean): AuthResult {
        val p = prefs ?: return AuthResult.Error("O app ainda está abrindo. Tente de novo.")
        if (p.contains("hash")) return AuthResult.Error("Este celular já tem uma conta. Entre com ela.")
        PasswordRules.emailError(emailRaw)?.let { return AuthResult.Error(it) }
        PasswordRules.passwordError(password)?.let { return AuthResult.Error(it) }
        if (password != confirm) return AuthResult.Error("As duas senhas não são iguais.")
        val salt = PasswordRules.newSalt()
        val hash = PasswordRules.hash(password, salt)
        p.edit()
            .putString("email", PasswordRules.normalizeEmail(emailRaw))
            .putString("salt", b64(salt)).putString("hash", b64(hash))
            .putInt("iter", PasswordRules.ITERATIONS)
            .putInt("fails", 0).putLong("lockUntil", 0L)
            .putBoolean("keep", keep).putBoolean("signedIn", true)
            .putLong("createdAt", System.currentTimeMillis())
            .apply()
        _state.value = AuthState.LOGGED_IN
        return AuthResult.Ok
    }

    fun login(emailRaw: String, password: String, keep: Boolean): AuthResult {
        val p = prefs ?: return AuthResult.Error("O app ainda está abrindo. Tente de novo.")
        if (!p.contains("hash")) return AuthResult.Error("Nenhuma conta neste celular. Faça o cadastro.")
        val wait = lockedSeconds()
        if (wait > 0) return AuthResult.Error("Muitas tentativas erradas. Espere ${waitText(wait)} e tente de novo.")
        val ok = PasswordRules.normalizeEmail(emailRaw) == p.getString("email", "") &&
            PasswordRules.matches(password, unb64(p.getString("salt", "")), unb64(p.getString("hash", "")), p.getInt("iter", PasswordRules.ITERATIONS))
        if (!ok) {
            val fails = p.getInt("fails", 0) + 1
            val lock = PasswordRules.lockSeconds(fails)
            p.edit().putInt("fails", fails).putLong("lockUntil", if (lock > 0) System.currentTimeMillis() + lock * 1000 else 0L).apply()
            // a mesma mensagem para e-mail ou senha errados: não revela qual dos dois falhou
            return AuthResult.Error(
                if (lock > 0) "E-mail ou senha incorretos. Espere ${waitText(lock)} para tentar de novo."
                else "E-mail ou senha incorretos."
            )
        }
        p.edit().putInt("fails", 0).putLong("lockUntil", 0L).putBoolean("keep", keep).putBoolean("signedIn", true).apply()
        _state.value = AuthState.LOGGED_IN
        return AuthResult.Ok
    }

    /** Segundos que faltam para liberar novas tentativas (0 = liberado). */
    fun lockedSeconds(): Long {
        val until = prefs?.getLong("lockUntil", 0L) ?: 0L
        val now = System.currentTimeMillis()
        return if (until > now) (until - now + 999) / 1000 else 0L
    }

    fun logout() {
        prefs?.edit()?.putBoolean("signedIn", false)?.apply()
        _state.value = AuthState.LOGGED_OUT
    }

    fun changePassword(old: String, new: String, confirm: String): AuthResult {
        val p = prefs ?: return AuthResult.Error("O app ainda está abrindo. Tente de novo.")
        if (!PasswordRules.matches(old, unb64(p.getString("salt", "")), unb64(p.getString("hash", "")), p.getInt("iter", PasswordRules.ITERATIONS)))
            return AuthResult.Error("A senha atual está errada.")
        PasswordRules.passwordError(new)?.let { return AuthResult.Error(it) }
        if (new != confirm) return AuthResult.Error("As duas senhas novas não são iguais.")
        val salt = PasswordRules.newSalt()
        p.edit().putString("salt", b64(salt)).putString("hash", b64(PasswordRules.hash(new, salt)))
            .putInt("iter", PasswordRules.ITERATIONS).apply()
        return AuthResult.Ok
    }

    /** Confere a senha de quem está logado (usado antes de apagar a conta). */
    fun passwordIsRight(password: String): Boolean {
        val p = prefs ?: return false
        return PasswordRules.matches(password, unb64(p.getString("salt", "")), unb64(p.getString("hash", "")), p.getInt("iter", PasswordRules.ITERATIONS))
    }

    /**
     * Apaga a conta e TUDO que o app guardou (registros, remédios, diário, relógio, chaves do agente) e reinicia o app.
     * Sem senha não há como recuperar nada: é a saída de quem esqueceu a senha, e por isso apaga os dados também.
     */
    fun wipeEverythingAndRestart(context: Context) {
        val app = context.applicationContext
        runCatching { Store.meds.value.forEach { Reminders.cancel(app, it) } }
        runCatching { app.filesDir.deleteRecursively(); app.filesDir.mkdirs() }
        runCatching { app.cacheDir.deleteRecursively() }
        val prefsDir = java.io.File(app.applicationInfo.dataDir, "shared_prefs")
        runCatching { prefsDir.listFiles()?.forEach { it.delete() } }
        runCatching { SecureBox.deleteKey() }
        app.packageManager.getLaunchIntentForPackage(app.packageName)?.let {
            app.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        }
        // o app reabre limpo: as listas em memória não podem sobreviver ao apagamento
        Process.killProcess(Process.myPid())
    }

    private fun waitText(s: Long) = if (s >= 90) "${(s + 59) / 60} minutos" else "$s segundos"
    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun unb64(s: String?) = Base64.decode(s.orEmpty(), Base64.NO_WRAP)
}

/**
 * Cifra textos pequenos (as chaves de API do agente) com uma chave AES que fica no Android Keystore
 * e não sai do aparelho. Se o Keystore falhar neste modelo de celular, devolve o texto como veio.
 */
object SecureBox {
    private const val ALIAS = "neurosense_chaves"
    private const val PREFIX = "enc1:"

    private fun key(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build()
            )
        }.generateKey()
    }.getOrNull()

    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return plain
        val k = key() ?: return plain
        return runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, k) }
            PREFIX + Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
        }.getOrDefault(plain)
    }

    /** Texto antigo sem prefixo (guardado antes desta versão) é devolvido como está. */
    fun decrypt(stored: String): String {
        if (!stored.startsWith(PREFIX)) return stored
        val k = key() ?: return ""
        return runCatching {
            val raw = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, raw.copyOfRange(0, 12))) }
            String(c.doFinal(raw.copyOfRange(12, raw.size)))
        }.getOrDefault("")
    }

    fun deleteKey() {
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS)
    }
}
