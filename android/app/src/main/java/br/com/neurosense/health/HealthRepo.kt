package br.com.neurosense.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.Period

/** Ponto de uma série temporal (instante + valor). */
data class Sample(val time: Instant, val value: Double)

data class SleepInfo(val start: Instant, val end: Instant) {
    val duration: Duration get() = Duration.between(start, end)
}

/**
 * Leitura (somente leitura) dos dados que o app do relógio (Fitbit) grava no Health Connect.
 */
class HealthRepo(private val context: Context) {

    val permissions = setOf(
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class),
        HealthPermission.getReadPermission(RestingHeartRateRecord::class),
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.getReadPermission(OxygenSaturationRecord::class),
    )

    fun isAvailable(): Boolean =
        HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    suspend fun grantedPermissions(): Set<String> =
        client.permissionController.getGrantedPermissions()

    suspend fun heartRate(from: Instant, to: Instant): List<Sample> {
        val out = mutableListOf<Sample>()
        var token: String? = null
        do {
            val resp = client.readRecords(
                ReadRecordsRequest(
                    recordType = HeartRateRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(from, to),
                    pageToken = token,
                )
            )
            resp.records.forEach { r ->
                r.samples.forEach { s ->
                    if (!s.time.isBefore(from) && !s.time.isAfter(to)) {
                        out += Sample(s.time, s.beatsPerMinute.toDouble())
                    }
                }
            }
            token = resp.pageToken
        } while (token != null)
        return out.sortedBy { it.time }
    }

    /** Média diária de batimentos dos últimos [days] dias (inclui hoje), no fuso local. */
    suspend fun dailyHeartRate(days: Long): Map<LocalDate, Double> {
        val end = LocalDate.now().plusDays(1).atStartOfDay()
        val start = end.minusDays(days)
        return client.aggregateGroupByPeriod(
            AggregateGroupByPeriodRequest(
                metrics = setOf(HeartRateRecord.BPM_AVG),
                timeRangeFilter = TimeRangeFilter.between(start, end),
                timeRangeSlicer = Period.ofDays(1),
            )
        ).mapNotNull { g ->
            g.result[HeartRateRecord.BPM_AVG]?.let { g.startTime.toLocalDate() to it.toDouble() }
        }.toMap()
    }

    suspend fun hrv(from: Instant, to: Instant): List<Sample> =
        client.readRecords(
            ReadRecordsRequest(HeartRateVariabilityRmssdRecord::class, TimeRangeFilter.between(from, to))
        ).records.map { Sample(it.time, it.heartRateVariabilityMillis) }.sortedBy { it.time }

    /** Oxigenação do sangue (SpO2, %). */
    suspend fun spo2(from: Instant, to: Instant): List<Sample> =
        client.readRecords(
            ReadRecordsRequest(OxygenSaturationRecord::class, TimeRangeFilter.between(from, to))
        ).records.map { Sample(it.time, it.percentage.value) }.sortedBy { it.time }

    suspend fun restingHeartRate(from: Instant, to: Instant): List<Sample> =
        client.readRecords(
            ReadRecordsRequest(RestingHeartRateRecord::class, TimeRangeFilter.between(from, to))
        ).records.map { Sample(it.time, it.beatsPerMinute.toDouble()) }.sortedBy { it.time }

    suspend fun steps(from: Instant, to: Instant): Long =
        client.aggregate(
            AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(from, to))
        )[StepsRecord.COUNT_TOTAL] ?: 0L

    suspend fun sleep(from: Instant, to: Instant): List<SleepInfo> =
        client.readRecords(
            ReadRecordsRequest(SleepSessionRecord::class, TimeRangeFilter.between(from, to))
        ).records.map { SleepInfo(it.startTime, it.endTime) }.sortedBy { it.start }
}
