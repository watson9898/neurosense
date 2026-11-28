package br.com.neurosense.agent

import br.com.neurosense.data.AlertLog
import br.com.neurosense.data.ContextEntry
import br.com.neurosense.data.Direction
import br.com.neurosense.data.EntryKind
import br.com.neurosense.data.Episode
import br.com.neurosense.data.Evidence
import br.com.neurosense.data.Finding
import br.com.neurosense.data.FoodEffect
import br.com.neurosense.data.Profile
import br.com.neurosense.data.ProfileEngine
import br.com.neurosense.data.Signature
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Monta o texto que o agente online recebe. É exatamente o que a tela mostra em "Ver o que será enviado".
 * Nunca inclui o nome da pessoa, nem as leituras brutas do relógio: só resumos e registros.
 */
object AgentSummary {
    const val EPISODE_DAYS = 60L
    const val ENTRY_DAYS = 14L
    private val br = Locale("pt", "BR")

    fun build(
        now: Long,
        zone: ZoneId,
        currentYear: Int,
        profile: Profile,
        episodes: List<Episode>,
        entries: List<ContextEntry>,
        alerts: List<AlertLog>,
        findings: List<Finding>,
        signature: Signature?,
        foodEffects: List<FoodEffect>,
        medNames: List<String>,
        missedDoseDays: Int,
        restingHr: Int?,
        memory: String,
    ): String {
        val fmt = DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(zone)
        val sb = StringBuilder()
        fun section(title: String) { sb.append("\n## ").append(title).append('\n') }
        fun num(v: Double) = String.format(br, "%.1f", v)

        sb.append("Registros pessoais de saúde (resumo gerado pelo app NeuroSense).\n")
        section("Pessoa")
        ProfileEngine.age(profile, currentYear)?.let { sb.append("Idade: $it anos\n") }
        ProfileEngine.bmi(profile)?.let { sb.append("IMC: ${num(it)}\n") }
        restingHr?.let { sb.append("Batimento de repouso habitual: $it bpm\n") }
        if (medNames.isNotEmpty()) sb.append("Remédios em uso (nomes como cadastrados): ${medNames.joinToString(", ")}\n")
        sb.append("Dias com dose esquecida nos últimos 30 dias: $missedDoseDays\n")

        section("Rotina habitual (preenchida pela pessoa)")
        val schedule = profile.schedule()
        if (schedule.isEmpty() && profile.work.isBlank() && profile.usualDay.isBlank() && profile.diet.isBlank()) sb.append("Não preenchida.\n")
        schedule.forEach { (k, v) -> sb.append("$k: $v\n") }
        if (profile.work.isNotBlank()) sb.append("Trabalho/estudo: ${profile.work}\n")
        if (profile.usualDay.isNotBlank()) sb.append("O que costuma fazer: ${profile.usualDay}\n")
        if (profile.diet.isNotBlank()) sb.append("O que costuma comer: ${profile.diet}\n")

        val recent = episodes.filter { now - it.startedAt <= EPISODE_DAYS * 86_400_000L }.sortedBy { it.startedAt }
        section("Episódios dos últimos $EPISODE_DAYS dias (${recent.size})")
        if (recent.isEmpty()) sb.append("Nenhum registrado.\n")
        recent.forEach { e ->
            sb.append("- ").append(fmt.format(Instant.ofEpochMilli(e.startedAt))).append(": ")
                .append(e.symptoms.joinToString(", ")).append("; intensidade ${e.intensity}/5")
            e.hr?.let { sb.append("; $it bpm") }
            e.stress?.let { sb.append("; tensão $it/100") }
            if (e.signs.isNotEmpty()) sb.append("; sinais no relógio: ${e.signs.joinToString(", ")}")
            e.place?.let { sb.append("; lugar: $it") }
            val before = entries.filter { it.kind != EntryKind.PLACE && it.at in (e.startedAt - 6 * 3_600_000L)..e.startedAt }
            if (before.isNotEmpty()) sb.append("; nas 6 h antes: ${before.joinToString(", ") { it.label }}")
            if (e.note.isNotBlank()) sb.append("; anotação: ${e.note}")
            sb.append('\n')
        }

        section("Padrões calculados pelo app (hipóteses estatísticas, poucos dados)")
        val shown = findings.filter { it.evidence != Evidence.WEAK }
        if (shown.isEmpty()) sb.append("Nenhum padrão com evidência suficiente ainda.\n")
        shown.forEach { f ->
            sb.append("- ${f.label}: ${f.episodesExposed} de ${f.episodesTotal} episódios (")
                .append("${(f.observedShare * 100).roundToInt()}% dos episódios em ${(f.expectedShare * 100).roundToInt()}% do tempo; ")
                .append(if (f.direction == Direction.MORE) "mais" else "menos").append(" que o esperado; ")
                .append(if (f.evidence == Evidence.STRONG) "padrão provável" else "padrão possível").append(")\n")
        }
        signature?.let { s ->
            sb.append("Nos 30 min antes de ${s.n} episódios: tensão média ${s.preStress.roundToInt()} (habitual ${s.usualStress.roundToInt()}), ")
                .append("batimento ${s.preHr.roundToInt()} bpm (habitual ${s.usualHr.roundToInt()}).\n")
        }
        if (foodEffects.isNotEmpty()) {
            sb.append("Variação da tensão do corpo até 2 h depois de cada alimento:\n")
            foodEffects.forEach { sb.append("- ${it.label} (${it.n} registros): ${if (it.delta >= 0) "+" else ""}${num(it.delta)}\n") }
        }

        val recentAlerts = alerts.filter { now - it.at <= EPISODE_DAYS * 86_400_000L }
        section("Avisos de sinais coincidindo (suor, tremor, pele, tensão)")
        sb.append("Total: ${recentAlerts.size}; marcados como alarme falso: ${recentAlerts.count { it.falseAlarm }}\n")

        val lately = entries.filter { now - it.at <= ENTRY_DAYS * 86_400_000L }
        section("Registros de comida, hábitos e lugares nos últimos $ENTRY_DAYS dias (${lately.size})")
        lately.groupBy { it.kind }.forEach { (kind, list) ->
            val name = when (kind) { EntryKind.FOOD -> "Comida/bebida"; EntryKind.HABIT -> "Hábitos"; EntryKind.PLACE -> "Lugares"; EntryKind.MED -> "Remédios extras (fora do horário)" }
            sb.append("$name: ").append(list.groupingBy { it.label }.eachCount().entries.sortedByDescending { it.value }
                .joinToString(", ") { "${it.key} ×${it.value}" }).append('\n')
        }

        if (memory.isNotBlank()) {
            section("Conclusões da análise anterior (podem estar desatualizadas)")
            sb.append(memory.trim()).append('\n')
        }
        return sb.toString()
    }
}
