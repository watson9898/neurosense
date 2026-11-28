package br.com.neurosense.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Cadastro da pessoa. Fica só no celular. [diet] = a dieta/plano alimentar escrito por ela. */
data class Profile(
    val name: String = "",
    val birthYear: Int? = null,
    val weightKg: Double? = null,
    val heightCm: Double? = null,
    val diet: String = "",
    /** Rotina habitual: horários (HH:mm, vazio = não informado) e o que a pessoa costuma fazer. */
    val wake: String = "",
    val breakfast: String = "",
    val lunch: String = "",
    val dinner: String = "",
    val bed: String = "",
    val work: String = "",
    val usualDay: String = "",
) {
    /** Horários preenchidos, em ordem do dia, para mostrar e para o agente. */
    fun schedule(): List<Pair<String, String>> = listOf(
        "Acordar" to wake, "Café da manhã" to breakfast, "Almoço" to lunch, "Jantar" to dinner, "Dormir" to bed,
    ).filter { it.second.isNotBlank() }
}

/** Faixas de IMC da Organização Mundial da Saúde para adultos. */
object ProfileConfig {
    const val BMI_UNDER = 18.5
    const val BMI_OVER = 25.0
    const val BMI_OBESE = 30.0
}

object ProfileEngine {
    /** IMC = peso (kg) / altura (m)². null se faltar peso ou altura, ou se os valores não fizerem sentido. */
    fun bmi(p: Profile): Double? {
        val w = p.weightKg ?: return null
        val h = (p.heightCm ?: return null) / 100.0
        if (w !in 20.0..400.0 || h !in 0.8..2.6) return null
        return w / (h * h)
    }

    /** Nome da faixa da OMS para adultos. É uma classificação geral, não uma avaliação de saúde. */
    fun bmiLabel(bmi: Double): String = when {
        bmi < ProfileConfig.BMI_UNDER -> "abaixo do peso"
        bmi < ProfileConfig.BMI_OVER -> "peso normal"
        bmi < ProfileConfig.BMI_OBESE -> "sobrepeso"
        else -> "obesidade"
    }

    fun age(p: Profile, currentYear: Int): Int? = p.birthYear?.let { currentYear - it }?.takeIf { it in 0..120 }
}

object ProfileStore {
    private var prefs: SharedPreferences? = null
    private val _profile = MutableStateFlow(Profile())
    val profile: StateFlow<Profile> = _profile

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("perfil", Context.MODE_PRIVATE)
        prefs = p
        _profile.value = Profile(
            name = p.getString("name", "").orEmpty(),
            birthYear = p.getInt("birthYear", 0).takeIf { it > 0 },
            weightKg = p.getFloat("weightKg", 0f).takeIf { it > 0 }?.toDouble(),
            heightCm = p.getFloat("heightCm", 0f).takeIf { it > 0 }?.toDouble(),
            diet = p.getString("diet", "").orEmpty(),
            wake = p.getString("wake", "").orEmpty(),
            breakfast = p.getString("breakfast", "").orEmpty(),
            lunch = p.getString("lunch", "").orEmpty(),
            dinner = p.getString("dinner", "").orEmpty(),
            bed = p.getString("bed", "").orEmpty(),
            work = p.getString("work", "").orEmpty(),
            usualDay = p.getString("usualDay", "").orEmpty(),
        )
    }

    fun save(profile: Profile) {
        _profile.value = profile
        prefs?.edit()
            ?.putString("name", profile.name)
            ?.putInt("birthYear", profile.birthYear ?: 0)
            ?.putFloat("weightKg", profile.weightKg?.toFloat() ?: 0f)
            ?.putFloat("heightCm", profile.heightCm?.toFloat() ?: 0f)
            ?.putString("diet", profile.diet)
            ?.putString("wake", profile.wake)?.putString("breakfast", profile.breakfast)?.putString("lunch", profile.lunch)
            ?.putString("dinner", profile.dinner)?.putString("bed", profile.bed)?.putString("work", profile.work)
            ?.putString("usualDay", profile.usualDay)
            ?.apply()
    }
}
