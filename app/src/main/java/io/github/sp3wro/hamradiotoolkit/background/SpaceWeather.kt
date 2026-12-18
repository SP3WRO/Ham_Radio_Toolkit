package io.github.sp3wro.hamradiotoolkit.background

import io.github.sp3wro.hamradiotoolkit.R
import io.github.sp3wro.hamradiotoolkit.AppStrings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

data class KpReading(val timeTag: String, val kp: Double)

data class GeomagneticAlert(val productId: String, val issued: String, val issuedMs: Long, val headline: String)

enum class NoaaAlertKind { WATCH, WARNING, EXTENDED_WARNING, ALERT, CONTINUED_ALERT, SUMMARY }

/** Rodzaj burzy wg skal NOAA: G – geomagnetyczna, R – zaniki radiowe (rozbłysk), S – radiacyjna (protony). */
enum class NoaaStormTopic { GEOMAGNETIC, RADIO_BLACKOUT, RADIATION }

/**
 * Komunikat NOAA SWPC o burzy (do panelu na ekranie propagacji).
 * [level] – np. "G1", "R2", "S1" albo "K4", gdy indeks K nie sięga skali burz.
 * [validToMs] – koniec ważności ostrzeżenia (WARNING), [forecast] – prognoza na kolejne dni (WATCH).
 */
data class NoaaStormAlert(
    val productId: String,
    val issuedMs: Long,
    val kind: NoaaAlertKind,
    val topic: NoaaStormTopic,
    val headline: String,
    val level: String?,
    val severity: Int,
    val validToMs: Long?,
    val forecast: String?,
    val comment: String?,
    val message: String
) {
    /** Ostrzeżenie już nieaktualne: minął czas ważności albo alert sprzed ponad doby. */
    fun isExpired(nowMs: Long): Boolean = when {
        validToMs != null -> validToMs < nowMs
        kind == NoaaAlertKind.WATCH -> nowMs - issuedMs > 3 * 24 * 3600_000L
        else -> nowMs - issuedMs > 24 * 3600_000L
    }
}

// Dane NOAA SWPC: services.swpc.noaa.gov/products/noaa-planetary-k-index.json i alerts.json
object SpaceWeather {
    const val KP_URL = "https://services.swpc.noaa.gov/products/noaa-planetary-k-index.json"
    const val ALERTS_URL = "https://services.swpc.noaa.gov/products/alerts.json"

    private val json = Json { ignoreUnknownKeys = true }

    /** Najnowszy odczyt Kp. Obsługuje format obiektów ({"time_tag","Kp"}) i starszy – tablicę z nagłówkiem. */
    fun latestKp(body: String): KpReading? {
        val rows = json.parseToJsonElement(body).jsonArray
        val readings = rows.mapNotNull { row ->
            when (row) {
                is JsonObject -> {
                    val time = (row["time_tag"] as? JsonPrimitive)?.contentOrNull
                    val kp = ((row["Kp"] ?: row["kp"]) as? JsonPrimitive)?.doubleOrNull
                    if (time != null && kp != null) KpReading(time, kp) else null
                }
                is JsonArray -> {
                    val time = row.getOrNull(0)?.jsonPrimitive?.contentOrNull
                    val kp = row.getOrNull(1)?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
                    if (time != null && kp != null) KpReading(time, kp) else null
                }
                else -> null
            }
        }
        return readings.maxByOrNull { it.timeTag }
    }

    /** Ostrzeżenia geomagnetyczne (WATCH/WARNING/ALERT) wydane po [sinceMs]. */
    fun geomagneticAlerts(body: String, sinceMs: Long): List<GeomagneticAlert> {
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return json.parseToJsonElement(body).jsonArray.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val message = (obj["message"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val issued = (obj["issue_datetime"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val productId = (obj["product_id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val issuedMs = runCatching { format.parse(issued.take(19))!!.time }.getOrNull() ?: return@mapNotNull null
            if (issuedMs < sinceMs) return@mapNotNull null
            val headline = message.lines().map { it.trim() }.firstOrNull { line ->
                (line.startsWith("WATCH:") || line.startsWith("WARNING:") || line.startsWith("ALERT:")) &&
                    line.contains("Geomagnetic", ignoreCase = true)
            } ?: return@mapNotNull null
            GeomagneticAlert(productId, issued, issuedMs, headline)
        }.sortedBy { it.issuedMs }
    }

    private val headlineRegex = Regex(
        "^(CANCEL WATCH|CANCEL WARNING|CANCEL ALERT|CANCEL SUMMARY|EXTENDED WARNING|CONTINUED ALERT|WATCH|WARNING|ALERT|SUMMARY):\\s*(.+)$"
    )
    private val scaleRegex = Regex("NOAA Scale:\\s*([GRS][1-5])")
    private val categoryRegex = Regex("Category\\s+([GRS][1-5])")
    private val kIndexRegex = Regex("K-index of (\\d)")

    /**
     * Komunikaty NOAA o burzach (geomagnetycznych, zanikach radiowych i burzach radiacyjnych) wydane
     * w ostatnich [windowHours] godzinach – po jednym, najnowszym na produkt (kolejne wydania zastępują
     * poprzednie, odwołane znikają). Od najnowszych.
     */
    fun stormAlerts(body: String, nowMs: Long, windowHours: Int = 72): List<NoaaStormAlert> {
        val issueFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val validFormat = SimpleDateFormat("yyyy MMM dd HHmm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val since = nowMs - windowHours * 3600_000L
        data class Parsed(val productId: String, val issuedMs: Long, val cancel: Boolean, val alert: NoaaStormAlert?)

        val parsed = json.parseToJsonElement(body).jsonArray.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val message = (obj["message"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val issued = (obj["issue_datetime"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val productId = (obj["product_id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val issuedMs = runCatching { issueFormat.parse(issued.take(19))!!.time }.getOrNull() ?: return@mapNotNull null
            if (issuedMs < since) return@mapNotNull null
            val lines = message.lines().map { it.trim() }
            val match = lines.firstNotNullOfOrNull { headlineRegex.find(it) } ?: return@mapNotNull null
            val prefix = match.groupValues[1]
            val headline = match.groupValues[2].trim()
            val topic = when {
                headline.contains("Geomagnetic", ignoreCase = true) -> NoaaStormTopic.GEOMAGNETIC
                headline.contains("X-ray", ignoreCase = true) -> NoaaStormTopic.RADIO_BLACKOUT
                headline.contains("Proton", ignoreCase = true) -> NoaaStormTopic.RADIATION
                else -> return@mapNotNull null
            }
            if (prefix.startsWith("CANCEL")) return@mapNotNull Parsed(productId, issuedMs, cancel = true, alert = null)
            val kind = when (prefix) {
                "WATCH" -> NoaaAlertKind.WATCH
                "WARNING" -> NoaaAlertKind.WARNING
                "EXTENDED WARNING" -> NoaaAlertKind.EXTENDED_WARNING
                "CONTINUED ALERT" -> NoaaAlertKind.CONTINUED_ALERT
                "SUMMARY" -> NoaaAlertKind.SUMMARY
                else -> NoaaAlertKind.ALERT
            }
            val scale = scaleRegex.find(message)?.groupValues?.get(1)
                ?: categoryRegex.find(headline)?.groupValues?.get(1)
            val kIndex = kIndexRegex.find(headline)?.groupValues?.get(1)?.toIntOrNull()
            val level = scale ?: kIndex?.let { k -> if (k >= 5) "G${k - 4}" else "K$k" }
            val severity = level?.drop(1)?.toIntOrNull()?.let { if (level.startsWith("K")) 0 else it } ?: 0
            val validTo = lines.firstOrNull { it.startsWith("Valid To:") }
                ?.removePrefix("Valid To:")?.trim()?.removeSuffix("UTC")?.trim()
                ?.let { runCatching { validFormat.parse(it)!!.time }.getOrNull() }
            val forecastIndex = lines.indexOfFirst { it.startsWith("Highest Storm Level Predicted by Day") }
            val forecast = lines.getOrNull(forecastIndex + 1)?.takeIf { forecastIndex >= 0 && it.isNotBlank() }
                ?.replace(Regex("\\s{2,}"), "  ")
            val comment = lines.firstOrNull { it.startsWith("Comment:") }?.removePrefix("Comment:")?.trim()?.takeIf { it.isNotEmpty() }
            val text = message.substringBefore("NOAA Space Weather Scale descriptions").trim()
            Parsed(productId, issuedMs, cancel = false, alert = NoaaStormAlert(
                productId, issuedMs, kind, topic, headline, level, severity, validTo, forecast, comment, text
            ))
        }
        // Najnowsze wydanie każdego produktu; jeśli to odwołanie – produkt pomijamy
        return parsed.groupBy { it.productId.ifEmpty { it.alert?.headline.orEmpty() } }
            .values.mapNotNull { versions -> versions.maxByOrNull { it.issuedMs }?.takeIf { !it.cancel }?.alert }
            .sortedByDescending { it.issuedMs }
    }

    /** Skala NOAA: Kp 5 = G1 ... Kp 9 = G5. */
    fun gScale(kp: Double): Int = when {
        kp >= 9.0 -> 5
        kp >= 8.0 -> 4
        kp >= 7.0 -> 3
        kp >= 6.0 -> 2
        kp >= 5.0 -> 1
        else -> 0
    }

    fun describe(kp: Double): String {
        val g = gScale(kp)
        val base = String.format(Locale.US, "Kp = %.1f", kp) + if (g > 0) AppStrings.get(R.string.sw_storm_g, g) else ""
        val hint = when {
            kp >= 7.0 -> AppStrings.get(R.string.sw_kp7)
            kp >= 6.0 -> AppStrings.get(R.string.sw_kp6)
            kp >= 5.0 -> AppStrings.get(R.string.sw_kp5)
            else -> AppStrings.get(R.string.sw_elevated)
        }
        return "$base. $hint"
    }
}
