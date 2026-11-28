package br.com.neurosense.agent

import android.content.Context
import android.content.SharedPreferences
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.BadRequestException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration

/** Estado do agente online. Tudo vem desligado; as chaves ficam só na área privada do app. */
data class AgentState(
    val enabled: Boolean = false,
    val claudeKey: String = "",
    val geminiKey: String = "",
    val geminiModel: String = AgentConfig.GEMINI_MODEL,
    val lastAt: Long = 0L,
    val claude: String = "",
    val gemini: String = "",
    val cross: String = "",
    /** O que a última análise concluiu: entra no próximo envio, para o agente acumular o que aprendeu. */
    val memory: String = "",
)

object AgentConfig {
    const val CLAUDE_MODEL = "claude-opus-5-5"
    /** Nome do modelo do Gemini: editável na tela, porque os nomes mudam com frequência. */
    const val GEMINI_MODEL = "gemini-2.5-flash"
    const val MAX_TOKENS = 16_000L

    const val SYSTEM = "Você analisa registros pessoais de saúde de um adulto que usa um relógio com sensores e anota episódios " +
        "(déjà vu, quase convulsão, suor frio, tremor e outros). Os dados vêm de um aplicativo pessoal e são poucos.\n" +
        "Regras:\n" +
        "- Não dê diagnóstico e não diga que a pessoa tem ou terá uma crise.\n" +
        "- Não sugira iniciar, parar ou mudar a dose de nenhum remédio.\n" +
        "- Trate tudo como hipótese e diga quando os dados são insuficientes.\n" +
        "- Se algo indicar risco imediato, diga para procurar atendimento médico.\n" +
        "- Responda em português do Brasil, em texto simples, sem markdown, com no máximo 350 palavras.\n" +
        "Organize em quatro partes com estes títulos: PADRÕES QUE PARECEM CONSISTENTES; HIPÓTESES PARA TESTAR " +
        "(o que vale registrar nos próximos dias); PERGUNTAS PARA LEVAR AO NEUROLOGISTA; LIMITES DESTA ANÁLISE."

    const val CROSS = "Abaixo estão duas análises independentes dos mesmos registros, feitas por dois modelos diferentes. " +
        "Compare as duas em texto simples, sem markdown, em português do Brasil, com no máximo 250 palavras, nestas partes: " +
        "ONDE AS DUAS CONCORDAM; ONDE DIVERGEM (e qual dado resolveria a dúvida); TRÊS PRÓXIMOS PASSOS DE REGISTRO. " +
        "Mantenha as mesmas regras: sem diagnóstico e sem orientação sobre remédios."
}

/** O ouvinte de "Seu dia": escuta, registra e acalma. Não é psicólogo e não opina. */
object ListenerConfig {
    const val NOTES_MARK = "###ANOTACOES###"
    /** Quantos relatos anteriores vão junto, para dar continuidade à conversa. */
    const val RECENT = 3

    const val SYSTEM = "Você é um ouvinte acolhedor dentro de um aplicativo pessoal de saúde. A pessoa conta como foi o dia. " +
        "Você não é psicólogo nem médico e não deve se apresentar como tal.\n" +
        "Como responder:\n" +
        "- Escute. Devolva em poucas frases o que entendeu, com as palavras dela, para ela se sentir ouvida.\n" +
        "- Não dê opinião, não julgue, não diga o que ela deveria ter feito e não interprete a vida dela.\n" +
        "- Não dê diagnóstico e não fale de iniciar, parar ou mudar remédio.\n" +
        "- Só mencione cuidados amplamente reconhecidos como saudáveis e seguros para qualquer pessoa: respirar devagar, " +
        "beber água, descansar, dormir em horário regular, caminhar, pegar sol, conversar com alguém de confiança, " +
        "procurar o médico que já a acompanha. No máximo uma sugestão por resposta, e só se couber.\n" +
        "- Se a pessoa falar da própria fé, respeite e acolha: pode reconhecer que orar, meditar, ler um texto que a conforta " +
        "ou estar com a comunidade dela costuma trazer calma. Nunca sugira uma religião, nunca corrija a crença dela e " +
        "não traga religião se ela não trouxe.\n" +
        "- Tom calmo, simples e humano. No máximo 90 palavras. Português do Brasil, texto simples, sem markdown, sem listas.\n" +
        "- Se ela disser que pensa em se machucar, em morrer, ou que corre perigo agora, diga com carinho que ela merece " +
        "ajuda imediata e que pode ligar para o CVV no 188 (gratuito, 24 horas) ou para o SAMU no 192, e chamar alguém de confiança.\n" +
        "Depois da resposta, escreva em uma linha separada exatamente " + NOTES_MARK + " e, abaixo, as anotações atualizadas " +
        "sobre essa pessoa: fatos que ela contou (rotina, pessoas importantes, o que a acalma, o que a preocupa, fé, " +
        "sintomas que relatou), em frases curtas, no máximo 150 palavras, sem opinião e sem diagnóstico. " +
        "Parta das anotações anteriores, corrija o que mudou e não invente nada."

    /** Separa a resposta mostrada à pessoa das anotações que o ouvinte guarda. */
    fun split(raw: String): Pair<String, String?> {
        val i = raw.indexOf(NOTES_MARK)
        if (i < 0) return raw.trim() to null
        return raw.substring(0, i).trim() to raw.substring(i + NOTES_MARK.length).trim().ifBlank { null }
    }

    fun userMessage(text: String, notes: String, recent: List<Pair<String, String>>): String {
        val sb = StringBuilder()
        if (notes.isNotBlank()) sb.append("Anotações anteriores sobre a pessoa:\n").append(notes.trim()).append("\n\n")
        if (recent.isNotEmpty()) {
            sb.append("Relatos anteriores (do mais antigo ao mais novo):\n")
            recent.forEach { (t, r) -> sb.append("Ela: ").append(t).append('\n'); if (r.isNotBlank()) sb.append("Você: ").append(r).append('\n') }
            sb.append('\n')
        }
        return sb.append("Relato de agora:\n").append(text.trim()).toString()
    }
}

object AgentStore {
    private var prefs: SharedPreferences? = null
    private val _state = MutableStateFlow(AgentState())
    val state: StateFlow<AgentState> = _state

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("agente", Context.MODE_PRIVATE)
        prefs = p
        _state.value = AgentState(
            enabled = p.getBoolean("enabled", false),
            claudeKey = br.com.neurosense.auth.SecureBox.decrypt(p.getString("claudeKey", "").orEmpty()),
            geminiKey = br.com.neurosense.auth.SecureBox.decrypt(p.getString("geminiKey", "").orEmpty()),
            geminiModel = p.getString("geminiModel", AgentConfig.GEMINI_MODEL).orEmpty().ifBlank { AgentConfig.GEMINI_MODEL },
            lastAt = p.getLong("lastAt", 0L),
            claude = p.getString("claude", "").orEmpty(),
            gemini = p.getString("gemini", "").orEmpty(),
            cross = p.getString("cross", "").orEmpty(),
            memory = p.getString("memory", "").orEmpty(),
        )
    }

    fun save(s: AgentState) {
        _state.value = s
        prefs?.edit()
            ?.putBoolean("enabled", s.enabled)?.putString("claudeKey", br.com.neurosense.auth.SecureBox.encrypt(s.claudeKey))
            ?.putString("geminiKey", br.com.neurosense.auth.SecureBox.encrypt(s.geminiKey))
            ?.putString("geminiModel", s.geminiModel)?.putLong("lastAt", s.lastAt)?.putString("claude", s.claude)
            ?.putString("gemini", s.gemini)?.putString("cross", s.cross)?.putString("memory", s.memory)?.apply()
    }

    /** Desliga e apaga chaves, respostas e o que o agente tinha aprendido. */
    fun wipe() = save(AgentState())
}

/** Resultado de uma chamada: texto ou a explicação do erro, sempre em português. */
class Reply(val text: String, val ok: Boolean)

object AgentRunner {

    /** Envia [summary] aos modelos que têm chave, cruza as duas respostas e guarda o resultado. */
    suspend fun run(summary: String): AgentState = coroutineScope {
        val s = AgentStore.state.value
        if (!s.enabled) return@coroutineScope s
        val claude = if (s.claudeKey.isNotBlank()) async(Dispatchers.IO) { claude(s.claudeKey, AgentConfig.SYSTEM, summary) } else null
        val gemini = if (s.geminiKey.isNotBlank()) async(Dispatchers.IO) { gemini(s.geminiKey, s.geminiModel, AgentConfig.SYSTEM, summary) } else null
        val c = claude?.await()
        val g = gemini?.await()

        var cross = ""
        if (c?.ok == true && g?.ok == true) {
            val both = "ANÁLISE A (Claude):\n${c.text}\n\nANÁLISE B (Gemini):\n${g.text}"
            cross = withContext(Dispatchers.IO) { claude(s.claudeKey, AgentConfig.CROSS, both) }.text
        }
        val memory = when {
            cross.isNotBlank() -> cross
            c?.ok == true -> c.text
            g?.ok == true -> g.text
            else -> s.memory
        }
        val next = AgentStore.state.value.copy(
            lastAt = System.currentTimeMillis(), claude = c?.text.orEmpty(), gemini = g?.text.orEmpty(), cross = cross, memory = memory,
        )
        AgentStore.save(next)
        next
    }

    /**
     * Ouvinte de "Seu dia". Usa o Claude se houver chave, senão o Gemini. Devolve a resposta para mostrar
     * e as anotações atualizadas (null = não mudou). Só é chamado com o agente ligado.
     */
    suspend fun listen(text: String, notes: String, recent: List<Pair<String, String>>): Pair<Reply, String?> {
        val s = AgentStore.state.value
        val user = ListenerConfig.userMessage(text, notes, recent)
        val raw = withContext(Dispatchers.IO) {
            when {
                !s.enabled -> Reply("", false)
                s.claudeKey.isNotBlank() -> claude(s.claudeKey, ListenerConfig.SYSTEM, user)
                s.geminiKey.isNotBlank() -> gemini(s.geminiKey, s.geminiModel, ListenerConfig.SYSTEM, user)
                else -> Reply("Salve uma chave na página do agente para o ouvinte responder.", false)
            }
        }
        if (!raw.ok) return raw to null
        val (reply, newNotes) = ListenerConfig.split(raw.text)
        return Reply(reply, true) to newNotes
    }

    // ---------- Claude: SDK oficial da Anthropic ----------
    fun claude(key: String, system: String, user: String): Reply {
        fun params(withFallback: Boolean): MessageCreateParams {
            val b = MessageCreateParams.builder()
                .model(AgentConfig.CLAUDE_MODEL)
                .maxTokens(AgentConfig.MAX_TOKENS)
                .system(system)
                .addUserMessage(user)
                .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.MEDIUM).build())
            // se o modelo recusar, a própria API tenta um modelo alternativo (recurso beta, não testado aqui)
            if (withFallback) {
                b.putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
                b.putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
            }
            return b.build()
        }
        return try {
            val client = AnthropicOkHttpClient.builder().apiKey(key.trim()).timeout(Duration.ofMinutes(4)).build()
            val message = try {
                client.messages().create(params(withFallback = true))
            } catch (e: BadRequestException) {
                client.messages().create(params(withFallback = false))
            }
            val text = message.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("\n").trim()
            val stop = message.stopReason().map { it.toString() }.orElse("")
            when {
                stop.contains("refusal", ignoreCase = true) -> Reply("O Claude não quis analisar este conteúdo.", false)
                text.isEmpty() -> Reply("O Claude respondeu vazio.", false)
                else -> Reply(text, true)
            }
        } catch (e: UnauthorizedException) {
            Reply("Chave do Claude recusada. Confira a chave em console.anthropic.com.", false)
        } catch (e: RateLimitException) {
            Reply("Limite de uso do Claude atingido. Tente de novo mais tarde.", false)
        } catch (e: AnthropicServiceException) {
            Reply("O Claude devolveu um erro (${e.statusCode()}).", false)
        } catch (e: AnthropicIoException) {
            Reply("Sem conexão com o Claude. Confira a internet.", false)
        } catch (e: Exception) {
            Reply("Não foi possível falar com o Claude (${e.javaClass.simpleName}).", false)
        }
    }

    // ---------- Gemini: API REST do Google ----------
    fun gemini(key: String, model: String, system: String, user: String): Reply {
        var conn: HttpURLConnection? = null
        return try {
            val name = model.trim().removePrefix("models/")
            conn = (URL("https://generativelanguage.googleapis.com/v1beta/models/$name:generateContent").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = 240_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("x-goog-api-key", key.trim())
            }
            val body = JSONObject()
                .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", user)))))
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            when {
                code == 400 && raw.contains("API key", ignoreCase = true) || code == 401 || code == 403 ->
                    Reply("Chave do Gemini recusada. Confira a chave em aistudio.google.com.", false)
                code == 404 -> Reply("O Gemini não conhece o modelo \"$name\". Troque o nome do modelo.", false)
                code == 429 -> Reply("Limite de uso do Gemini atingido. Tente de novo mais tarde.", false)
                code !in 200..299 -> Reply("O Gemini devolveu um erro ($code).", false)
                else -> {
                    val parts = JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                    val text = (0 until (parts?.length() ?: 0)).joinToString("\n") { parts!!.getJSONObject(it).optString("text") }.trim()
                    if (text.isEmpty()) Reply("O Gemini não devolveu texto (pode ter bloqueado o conteúdo).", false) else Reply(text, true)
                }
            }
        } catch (e: java.io.IOException) {
            Reply("Sem conexão com o Gemini. Confira a internet.", false)
        } catch (e: Exception) {
            Reply("Não foi possível falar com o Gemini (${e.javaClass.simpleName}).", false)
        } finally {
            conn?.disconnect()
        }
    }
}
