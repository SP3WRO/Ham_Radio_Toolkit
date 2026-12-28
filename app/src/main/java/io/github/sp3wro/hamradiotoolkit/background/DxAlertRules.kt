package io.github.sp3wro.hamradiotoolkit.background

import io.github.sp3wro.hamradiotoolkit.data.preferences.DxAlertSettings
import io.github.sp3wro.hamradiotoolkit.data.repository.WorkedSlot
import io.github.sp3wro.hamradiotoolkit.ui.screens.guessModeFromSpot
import io.github.sp3wro.hamradiotoolkit.utils.Callsigns
import io.github.sp3wro.hamradiotoolkit.utils.LogStatistics
import java.util.Locale

/** Powód alertu, od najważniejszego. */
enum class DxAlertReason { WATCHED_CALL, NEW_COUNTRY, NEW_BAND, NEW_MODE }

/** Które spoty zasługują na powiadomienie – zgodnie z ustawieniami użytkownika i jego dziennikiem. */
object DxAlertRules {
    // Częstotliwości FT8 i FT4: spot bez opisu emisji w tym miejscu to łączność cyfrowa, nie SSB
    private val DIGI_DIALS = listOf(
        1840.0, 3573.0, 3575.0, 5357.0, 7047.5, 7074.0, 10136.0, 10140.0, 14074.0, 14080.0, 18100.0, 18104.0,
        21074.0, 21140.0, 24915.0, 24919.0, 28074.0, 28180.0, 50313.0, 50318.0, 50323.0, 70154.0, 144174.0
    )

    /** CW / PHONE / DIGI na podstawie komentarza, a bez niego – częstotliwości. */
    fun modeGroup(khz: Double, info: String): String {
        val text = info.uppercase(Locale.US)
        val named = listOf("FT8", "FT4", "CW", "RTTY", "PSK", "DIGI", "SSB", "USB", "LSB", "FM").any { it in text }
        if (!named && DIGI_DIALS.any { khz in it..(it + 3.0) }) return "DIGI"
        if ("PSK" in text || "DIGI" in text) return "DIGI"
        return LogStatistics.modeGroup(guessModeFromSpot(khz, info))
    }

    /** Znaki obserwowane: dokładny (z /P, /MM itp.) albo początek z gwiazdką, np. "HF0*". */
    fun matchesCall(call: String, patterns: Set<String>): Boolean {
        val full = call.trim().uppercase(Locale.US)
        val base = Callsigns.baseCall(full)
        return patterns.any { p ->
            if (p.endsWith("*")) p.length > 1 && full.startsWith(p.dropLast(1)) else full == p || base == p
        }
    }

    fun parseCalls(text: String): Set<String> =
        text.uppercase(Locale.US).split(',', ';', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun areValidCalls(text: String): Boolean = parseCalls(text).all { Regex("[A-Z0-9/]{2,15}\\*?").matches(it) }

    fun reason(
        call: String, dxcc: Int?, band: String, modeGroup: String, worked: Set<WorkedSlot>, settings: DxAlertSettings
    ): DxAlertReason? {
        if (settings.bands.isNotEmpty() && band !in settings.bands) return null
        if (settings.modes.isNotEmpty() && modeGroup !in settings.modes) return null
        if (matchesCall(call, settings.calls)) return DxAlertReason.WATCHED_CALL
        // Przy pustym logu każdy kraj byłby "nowy" – to nie ma sensu, czekamy na pierwsze QSO
        if (dxcc == null || worked.isEmpty()) return null
        val country = worked.filter { it.dxcc == dxcc }
        return when {
            country.isEmpty() -> DxAlertReason.NEW_COUNTRY.takeIf { settings.newCountry }
            settings.newBand && country.none { it.band.equals(band, true) } -> DxAlertReason.NEW_BAND
            settings.newMode && country.none { LogStatistics.modeGroup(it.mode) == modeGroup } -> DxAlertReason.NEW_MODE
            else -> null
        }
    }

    /** Ten sam alert (znak albo kraj, na paśmie lub emisji) wraca dopiero po wybranym czasie. */
    fun key(reason: DxAlertReason, call: String, dxcc: Int?, band: String, modeGroup: String): String = when (reason) {
        DxAlertReason.WATCHED_CALL -> "dx_call_${Callsigns.baseCall(call)}_${band}_$modeGroup"
        DxAlertReason.NEW_MODE -> "dx_mode_${dxcc}_$modeGroup"
        else -> "dx_${dxcc}_$band"
    }
}

/** Cisza nocna: od pełnej godziny do pełnej godziny czasu lokalnego, także przez północ. */
data class QuietHours(val fromHour: Int, val toHour: Int) {
    fun contains(hour: Int): Boolean =
        if (fromHour <= toHour) hour in fromHour until toHour else hour >= fromHour || hour < toHour

    fun isNow(): Boolean = contains(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
}
