package io.github.sp3wro.hamradiotoolkit.utils

import io.github.sp3wro.hamradiotoolkit.data.model.QsoEntry
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/** Potwierdzenie z LoTW albo karta z eQSL; [modeGroup] – CW / PHONE / DIGI. */
data class QslRecord(val callsign: String, val datetimeUtc: String, val band: String, val mode: String, val modeGroup: String)

/** Dopasowanie potwierdzeń do łączności: znak, pasmo, czas ±30 min (jak w LoTW) i emisja. */
object QslMatcher {
    private const val WINDOW_MIN = 30L

    /** Rekordy z pliku ADIF; pomija niepełne i karty od nasłuchowców. */
    fun parse(adif: String): List<QslRecord> = AdifParser.parseRecords(adif).mapNotNull { f ->
        fun field(name: String) = f[name]?.trim().orEmpty().uppercase(Locale.US)
        val date = field("QSO_DATE")
        val time = field("TIME_ON")
        val call = field("CALL")
        val band = field("BAND").lowercase(Locale.US)
        val mode = field("SUBMODE").ifEmpty { field("MODE") }.ifEmpty { field("APP_LOTW_MODE") }
        if (call.isEmpty() || band.isEmpty() || date.length != 8 || time.length < 4 || field("APP_EQSL_SWL") == "Y") return@mapNotNull null
        val group = when (field("APP_LOTW_MODEGROUP")) {
            "CW" -> "CW"
            "PHONE" -> "PHONE"
            "DATA" -> "DIGI"
            else -> LogStatistics.modeGroup(mode)
        }
        QslRecord(
            call, "${date.take(4)}-${date.substring(4, 6)}-${date.substring(6, 8)} ${time.take(2)}:${time.substring(2, 4)}", band, mode, group
        )
    }

    /**
     * Identyfikatory potwierdzonych QSO. [strictMode] – emisja musi się zgadzać co do grupy (eQSL niczego nie
     * sprawdza). LoTW samo porównało oba logi, a emisję mógł zmienić program wysyłający, więc tam rozstrzyga
     * ona tylko wtedy, gdy pasuje kilka łączności.
     */
    fun match(logs: List<QsoEntry>, records: List<QslRecord>, strictMode: Boolean): Set<String> {
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        fun minutes(text: String): Long? = runCatching { format.parse(text)!!.time / 60_000L }.getOrNull()
        val index = logs.mapNotNull { q -> minutes(q.datetimeUtc)?.let { q to it } }
            .groupBy { (q, _) -> q.callsign.uppercase(Locale.US) to q.band.lowercase(Locale.US) }
        val confirmed = HashSet<String>()
        for (record in records) {
            val at = minutes(record.datetimeUtc) ?: continue
            var candidates = index[record.callsign to record.band].orEmpty().filter { (_, t) -> abs(t - at) <= WINDOW_MIN }
            if (strictMode) candidates = candidates.filter { (q, _) -> LogStatistics.modeGroup(q.mode) == record.modeGroup }
            if (candidates.size > 1) {
                candidates = candidates.filter { (q, _) -> q.mode.equals(record.mode, true) }
                    .ifEmpty { candidates.filter { (q, _) -> LogStatistics.modeGroup(q.mode) == record.modeGroup } }
                    .ifEmpty { candidates }
            }
            candidates.minByOrNull { (_, t) -> abs(t - at) }?.let { confirmed += it.first.id }
        }
        return confirmed
    }
}
