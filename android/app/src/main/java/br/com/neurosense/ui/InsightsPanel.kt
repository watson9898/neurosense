package br.com.neurosense.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.neurosense.data.ContextEntry
import br.com.neurosense.data.CorrelationConfig
import br.com.neurosense.data.Direction
import br.com.neurosense.data.Episode
import br.com.neurosense.data.Evidence
import br.com.neurosense.data.FactorKind
import br.com.neurosense.data.Finding
import br.com.neurosense.data.FoodEffect
import br.com.neurosense.live.Insights
import kotlin.math.roundToInt

/**
 * Hipóteses do motor de correlação: o que aparece junto dos episódios mais (ou menos) que o esperado,
 * como o corpo estava antes deles, e como reage ao que a pessoa come. Nunca afirma causa.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InsightsPanel(ins: Insights?, episodes: List<Episode>, entries: List<ContextEntry>) {
    var picked by remember { mutableStateOf("") }
    Panel {
        SectionLabel("Padrões observados", Blue)
        Text("O que parece influenciar", style = MaterialTheme.typography.titleLarge, color = Ink)
        if (ins == null) {
            Text("Analisando seus registros…", style = MaterialTheme.typography.bodyMedium, color = Muted)
            return@Panel
        }
        Text(
            "Últimos ${ins.periodDays} dia(s) · ${episodes.size} episódio(s) · ${entries.size} registro(s) de contexto · " +
                "${ins.sensorDays} dia(s) de relógio",
            style = MaterialTheme.typography.bodyMedium, color = Muted,
        )

        val keys = ins.findings.keys.toList()
        val symptom = if (picked in keys) picked else ""
        if (keys.size > 1) {
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                keys.forEach { k -> Chip(k.ifEmpty { "Todos" }, symptom == k, { picked = k }) }
            }
        }

        Spacer(Modifier.height(12.dp))
        val all = ins.findings[symptom].orEmpty()
        val shown = all.filter { it.evidence != Evidence.WEAK }
        val min = CorrelationConfig.MIN_EPISODES
        when {
            episodes.size < min -> Text(
                "Com $min ou mais episódios registrados o app começa a comparar horário, lugar, comida, hábitos, sono, " +
                    "remédio e tensão do corpo. Faltam ${min - episodes.size}. Enquanto isso, continue registrando o contexto.",
                style = MaterialTheme.typography.bodyMedium, color = Ink,
            )
            shown.isEmpty() -> Text(
                "Ainda sem padrão claro. ${all.size} fator(es) em observação, com poucos dados para afirmar algo.",
                style = MaterialTheme.typography.bodyMedium, color = Ink,
            )
            else -> {
                shown.take(8).forEachIndexed { i, f ->
                    if (i > 0) HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 10.dp))
                    FindingRow(f)
                }
                Spacer(Modifier.height(8.dp))
                Text("Barra = parte dos episódios que aconteceu com o fator presente. Traço = o que seria esperado por acaso.",
                    style = MaterialTheme.typography.labelMedium, color = Muted)
            }
        }

        ins.signatures[symptom]?.let { s ->
            Spacer(Modifier.height(16.dp))
            SectionLabel("Antes dos episódios")
            Spacer(Modifier.height(4.dp))
            val gap = s.preStress - s.usualStress
            Text(
                "Nos 30 min antes de ${s.n} episódios: tensão média ${s.preStress.roundToInt()} (habitual ${s.usualStress.roundToInt()}) " +
                    "e batimento ${s.preHr.roundToInt()} bpm (habitual ${s.usualHr.roundToInt()}).",
                style = MaterialTheme.typography.bodyMedium, color = Ink,
            )
            Text(
                when {
                    gap >= 10 -> "Seu corpo costuma se ativar antes. Quando isso se repetir, a tela inicial avisa."
                    gap <= -10 -> "Seu corpo costuma estar mais calmo que o habitual antes."
                    else -> "Sem diferença clara no relógio antes dos episódios."
                },
                style = MaterialTheme.typography.bodyMedium, color = Muted,
            )
        }

        Spacer(Modifier.height(16.dp))
        SectionLabel("Como seu corpo reage ao que você come")
        Spacer(Modifier.height(4.dp))
        if (ins.foodEffects.isEmpty()) {
            Text("Registre o mesmo alimento ${CorrelationConfig.FOOD_MIN_ENTRIES} vezes com o relógio no pulso para ver a reação.",
                style = MaterialTheme.typography.bodyMedium, color = Muted)
        } else {
            ins.foodEffects.take(8).forEach { e -> FoodRow(e, ins.findings[""].orEmpty()) }
        }

        Spacer(Modifier.height(14.dp))
        Text("São hipóteses a partir dos seus registros, não causas confirmadas. Mostre ao seu médico.",
            style = MaterialTheme.typography.bodyMedium, color = Muted)
    }
}

private fun title(f: Finding) = when (f.kind) {
    FactorKind.FOOD -> "${f.label} (até ${CorrelationConfig.FOOD_WINDOW_H} h depois)"
    FactorKind.HABIT -> "${f.label} (nas ${CorrelationConfig.HABIT_WINDOW_H} h seguintes)"
    FactorKind.PLACE -> "Lugar: ${f.label}"
    else -> f.label
}

@Composable
private fun FindingRow(f: Finding) {
    val more = f.direction == Direction.MORE
    val color = if (more) Red else Blue
    val expected = f.episodesTotal * f.expectedShare
    Row(verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(if (more) RedSoft else BlueSoft),
            contentAlignment = Alignment.Center,
        ) { Text(if (more) "▲" else "▼", color = color, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title(f), style = MaterialTheme.typography.bodyLarge, color = Ink, fontWeight = FontWeight.Medium)
            Text(
                "${f.episodesExposed} de ${f.episodesTotal} episódios · esperado ${dec1(expected)} · " +
                    (if (more) "${dec1(f.ratio)}× o esperado" else "menos que o esperado"),
                style = MaterialTheme.typography.bodyMedium, color = Muted,
            )
            Spacer(Modifier.height(6.dp))
            Canvas(
                Modifier.fillMaxWidth().height(8.dp).semantics {
                    contentDescription = "${(f.observedShare * 100).roundToInt()}% dos episódios com o fator; esperado ${(f.expectedShare * 100).roundToInt()}%"
                }
            ) {
                val r = CornerRadius(size.height / 2)
                drawRoundRect(Hairline, cornerRadius = r)
                val w = size.width * f.observedShare.toFloat()
                if (w > 0f) drawRoundRect(color, size = Size(maxOf(w, size.height), size.height), cornerRadius = r)
                val tx = (size.width * f.expectedShare.toFloat()).coerceIn(1.dp.toPx(), size.width - 1.dp.toPx())
                drawLine(Ink, Offset(tx, -3.dp.toPx()), Offset(tx, size.height + 3.dp.toPx()), 2.dp.toPx())
            }
            Spacer(Modifier.height(6.dp))
            Text(
                (if (f.evidence == Evidence.STRONG) "Padrão provável" else "Possível, ainda com poucos dados") +
                    (if (more) " · mais episódios" else " · menos episódios") +
                    (if (f.occasions > 0 && f.kind != FactorKind.STRESS) " · ${f.occasions} registro(s)" else ""),
                style = MaterialTheme.typography.labelMedium, color = Ink,
            )
        }
    }
}

@Composable
private fun FoodRow(e: FoodEffect, findings: List<Finding>) {
    val d = e.delta.roundToInt()
    val (verdict, color) = when {
        e.delta >= CorrelationConfig.FOOD_DELTA -> "eleva a tensão" to Amber
        e.delta <= -CorrelationConfig.FOOD_DELTA -> "acalma" to Blue
        else -> "sem efeito claro" to Muted
    }
    val linked = findings.firstOrNull { it.kind == FactorKind.FOOD && it.label == e.label && it.evidence != Evidence.WEAK }
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(50)).background(color))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("${e.label}: $verdict", style = MaterialTheme.typography.bodyLarge, color = Ink)
            Text(
                "tensão ${if (d > 0) "+" else if (d < 0) "−" else ""}${kotlin.math.abs(d)} nas 2 h seguintes · ${e.n} registros com relógio" +
                    (linked?.let { if (it.direction == Direction.MORE) " · aparece junto de mais episódios" else " · aparece junto de menos episódios" } ?: ""),
                style = MaterialTheme.typography.bodyMedium, color = Muted,
            )
        }
    }
}
