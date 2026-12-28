package io.github.sp3wro.hamradiotoolkit.data.model

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class QsoEntry(
    val id: String = UUID.randomUUID().toString(),
    val callsign: String,
    val datetimeUtc: String, // format: "yyyy-MM-dd HH:mm"
    val frequency: String,  // np. "14195" (w kHz)
    val band: String,       // np. "20m" (automatycznie wyliczane z częstotliwości)
    val mode: String,       // np. "SSB", "CW", "FT8"
    val rstSent: String,    // np. "59"
    val rstRcvd: String,    // np. "59"
    val comment: String = "",
    val name: String = "",
    val qth: String = "",
    val gridSquare: String = "",
    val dxcc: Int? = null,
    val country: String = "",
    val huntedRef: String = "", // obiekt POTA/WWFF korespondenta, np. "SP-0012" albo "SPFF-0001"
    val qrzUploaded: Boolean = false,
    val eqslUploaded: Boolean = false,
    /** QSO wysłane do QRZ, a potem poprawione – kolejna wysyłka ma zastąpić tamten wpis. */
    val qrzModified: Boolean = false,
    /** Mój obiekt POTA/WWFF w chwili łączności (kilka po przecinku, np. "SP-0012,SPFF-0001"). */
    val myRef: String = "",
    /** Potwierdzenia pobrane z LoTW i eQSL. */
    val lotwConfirmed: Boolean = false,
    val eqslConfirmed: Boolean = false
) {
    /**
     * Wersja do zapisania po edycji [before]: gdy zmieniły się dane widoczne dla korespondenta,
     * QSO wraca do kolejki wysyłki (wcześniej poprawki nigdy nie trafiały do QRZ i eQSL).
     */
    fun afterEditOf(before: QsoEntry): QsoEntry {
        // Potwierdzenie dotyczy konkretnego znaku, czasu, pasma i emisji – po ich zmianie trzeba je dopasować od nowa
        val sameContact = callsign == before.callsign && datetimeUtc == before.datetimeUtc && band == before.band && mode == before.mode
        val lotw = sameContact && before.lotwConfirmed
        val eqsl = sameContact && before.eqslConfirmed
        if (sentFields() == before.sentFields()) {
            return copy(qrzUploaded = before.qrzUploaded, eqslUploaded = before.eqslUploaded, qrzModified = before.qrzModified,
                lotwConfirmed = lotw, eqslConfirmed = eqsl)
        }
        return copy(lotwConfirmed = lotw, eqslConfirmed = eqsl, qrzUploaded = false, eqslUploaded = false, qrzModified = before.qrzUploaded || before.qrzModified)
    }

    // Kraj uzupełnia aplikacja sama, więc jego zmiana nie jest poprawką użytkownika
    private fun sentFields() = copy(
        dxcc = null, country = "", qrzUploaded = false, eqslUploaded = false, qrzModified = false,
        // Własny obiekt trafia tylko do plików ADIF, nie do QRZ i eQSL
        myRef = "", lotwConfirmed = false, eqslConfirmed = false
    )
}

/** Częstotliwość wpisana w kHz albo – gdy tylko tak trafia w pasmo – w MHz ("14.195", "10489.55"); null = to nie liczba. */
fun parseFrequencyKhz(text: String): Double? {
    val value = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 } ?: return null
    return if (bandForKhz(value) == null && bandForKhz(value * 1000) != null) value * 1000 else value
}

/** Zapis częstotliwości w kHz do dziennika; tekst, który nie jest liczbą, zostaje bez zmian. */
fun normalizeFrequencyKhz(text: String): String {
    val khz = parseFrequencyKhz(text) ?: return text.trim()
    return String.format(java.util.Locale.US, "%.3f", khz).trimEnd('0').trimEnd('.')
}

/** Pasmo dla wpisanej częstotliwości albo pusty tekst poza pasmami (nigdy pasmo "domyślne"). */
fun calculateBandFromFreq(freqStr: String): String = parseFrequencyKhz(freqStr)?.let { bandForKhz(it) }.orEmpty()

// Nazwy pasm jak w ADIF
private val BANDS: List<Pair<ClosedFloatingPointRange<Double>, String>> = listOf(
    135.7..137.8 to "2190m",
    472.0..479.0 to "630m",
    1800.0..2000.0 to "160m",
    3500.0..4000.0 to "80m",
    5250.0..5450.0 to "60m",
    7000.0..7300.0 to "40m",
    10100.0..10150.0 to "30m",
    14000.0..14350.0 to "20m",
    18068.0..18168.0 to "17m",
    21000.0..21450.0 to "15m",
    24890.0..24990.0 to "12m",
    28000.0..29700.0 to "10m",
    50000.0..54000.0 to "6m",
    70000.0..71000.0 to "4m",
    144000.0..148000.0 to "2m",
    222000.0..225000.0 to "1.25m",
    420000.0..450000.0 to "70cm",
    902000.0..928000.0 to "33cm",
    1240000.0..1300000.0 to "23cm",
    2300000.0..2450000.0 to "13cm",   // QO-100: nadawanie
    3300000.0..3500000.0 to "9cm",
    5650000.0..5925000.0 to "6cm",
    10000000.0..10500000.0 to "3cm",  // QO-100: odbiór
    24000000.0..24250000.0 to "1.25cm",
    47000000.0..47200000.0 to "6mm",
    75500000.0..81000000.0 to "4mm"
)

/** Pasmo amatorskie dla częstotliwości w kHz albo null poza pasmami. */
fun bandForKhz(khz: Double): String? = BANDS.firstOrNull { khz in it.first }?.second

/** Data i czas QSO: istniejąca data w formacie "yyyy-MM-dd HH:mm". */
fun isValidQsoDateTime(text: String): Boolean {
    if (!Regex("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}").matches(text)) return false
    val format = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).apply {
        isLenient = false
        timeZone = java.util.TimeZone.getTimeZone("UTC")
    }
    return runCatching { format.parse(text) }.getOrNull() != null
}
