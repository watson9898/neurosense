package br.com.neurosense.data

/** Um episódio registrado pela pessoa (o app não diagnostica; só registra o que foi sentido). */
data class Episode(
    val id: Long,
    /** Quando os sintomas começaram (epoch ms). */
    val startedAt: Long,
    val symptoms: List<String>,
    /** 1 (leve) a 5 (muito forte). */
    val intensity: Int,
    /** true = tomou, false = não tomou, null = não sabe. */
    val medsTakenToday: Boolean?,
    val note: String,
    /** Leitura automática do relógio no momento do episódio (null = sem leitura). */
    val hr: Int? = null,
    val stress: Int? = null,
    /** Lugar marcado na hora, se houver. */
    val place: String? = null,
    /** "celular" ou "relógio" (marcado pelo botão do relógio). */
    val source: String = "celular",
    /** Sinais que o relógio mostrava alterados na hora (suor, tremor, pele quente…). */
    val signs: List<String> = emptyList(),
)

data class Medication(
    /** Também é o instante (epoch ms) em que foi cadastrado. */
    val id: Long,
    val name: String,
    val dose: String,
    /** Horários no formato HH:mm. */
    val times: List<String>,
)

/** Uma dose marcada como tomada. [day] no formato yyyy-MM-dd. */
data class DoseLog(
    val medId: Long,
    val day: String,
    val time: String,
    val takenAt: Long,
)

/** Registro antigo da barra de sentimentos (mantido só para não perder o histórico). */
data class MoodLog(
    val at: Long,
    val level: Int,
)

/** [MED] = remédio extra, fora dos horários cadastrados (ex.: tomou porque passou mal). */
enum class EntryKind { FOOD, HABIT, PLACE, MED }

/** Um registro de contexto: o que comeu/bebeu, um hábito ou situação, ou onde está. */
data class ContextEntry(
    val id: Long,
    val at: Long,
    val kind: EntryKind,
    val label: String,
)

/** Sintomas oferecidos no registro rápido (lista definida pelo usuário). */
val SYMPTOMS = listOf(
    "Déjà vu",
    "Quase convulsão",
    "Suor frio",
    "Calafrio",
    "Tremor",
    "Pele quente",
    "Salivação",
    "Sentidos alterados",
    "Palpitação",
    "Tontura",
    "Ânsia / náusea",
    "Ansiedade",
    "Convulsão",
    "Desmaio",
    "Outro",
)

/** Sintoma provisório criado pelo botão do relógio, até a pessoa detalhar. */
const val WATCH_MARK = "Marcado no relógio"

/** Sintomas que contam como evento intenso no cálculo de estabilidade. */
val SEVERE_SYMPTOMS = setOf("Convulsão", "Desmaio")

val DEFAULT_FOODS = listOf(
    "Café", "Doce / açúcar", "Refeição pesada", "Refeição leve", "Fritura", "Chocolate",
    "Refrigerante", "Energético", "Álcool", "Fruta", "Água", "Pulei refeição",
)

val DEFAULT_HABITS = listOf(
    "Exercício", "Dormi mal", "Muita tela", "Trabalho tenso", "Discussão",
    "Calor forte", "Luz piscando", "Cochilo", "Respiração / pausa",
)

val DEFAULT_PLACES = listOf("Casa", "Trabalho", "Rua", "Transporte", "Mercado / loja", "Faculdade")
