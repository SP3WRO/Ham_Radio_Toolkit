package io.github.sp3wro.hamradiotoolkit.utils

import io.github.sp3wro.hamradiotoolkit.BuildConfig
import io.github.sp3wro.hamradiotoolkit.data.model.QsoEntry
import java.text.Normalizer

object AdifGenerator {
    private const val PROGRAM_ID = "Ham Radio Toolkit"
    private const val PROGRAM_VERSION = BuildConfig.VERSION_NAME
    private const val ADIF_VERSION = "3.1.4" // POTA_REF / WWFF_REF

    // Emisje, które w ADIF są podtrybami innej emisji
    private val SUBMODES = mapOf(
        "FT4" to "MFSK",
        "JS8" to "MFSK",
        "Q65" to "MFSK",
        "FST4" to "MFSK",
        "PSK31" to "PSK",
        "PSK63" to "PSK",
        "PSK125" to "PSK",
        "USB" to "SSB",
        "LSB" to "SSB"
    )

    fun generateAdif(entries: List<QsoEntry>, stationCallsign: String? = null): String {
        val sb = StringBuilder()
        sb.append(header()).append('\n')
        for (qso in entries) {
            sb.append(record(qso, stationCallsign, withUploadStatus = true)).append('\n')
        }
        return sb.toString()
    }

    /** Plik jednej aktywacji: MY_SIG / MY_SIG_INFO wymagane przez POTA i WWFF. */
    fun generateActivation(activation: ParkActivation, stationCallsign: String?): String {
        val sb = StringBuilder(header()).append('\n')
        for (qso in activation.qsos) sb.append(record(qso, stationCallsign, activation = activation)).append('\n')
        return sb.toString()
    }

    fun header(): String {
        val sb = StringBuilder()
        sb.append("Ham Radio Toolkit ADIF Export\n")
        sb.appendField("ADIF_VER", ADIF_VERSION).append('\n')
        sb.appendField("PROGRAMID", PROGRAM_ID).append('\n')
        sb.appendField("PROGRAMVERSION", PROGRAM_VERSION).append('\n')
        sb.append("<EOH>\n")
        return sb.toString()
    }

    /**
     * Jeden rekord zakończony <EOR> (bez nagłówka) – także do wysyłki pojedynczego QSO.
     * [withUploadStatus] – dopisuje, co już wysłano do QRZ i eQSL (plik z kopią dziennika), żeby po
     * przeniesieniu na inny telefon nie wysyłać wszystkiego od nowa. "M" = zmienione po wysłaniu.
     */
    fun record(qso: QsoEntry, stationCallsign: String? = null, withUploadStatus: Boolean = false, activation: ParkActivation? = null): String {
        val sb = StringBuilder()
        val parts = qso.datetimeUtc.split(" ")
        val datePart = parts.getOrNull(0)?.replace("-", "") ?: ""
        val timePart = parts.getOrNull(1)?.replace(":", "") ?: ""

        sb.appendField("CALL", qso.callsign.uppercase())
        if (datePart.length == 8) sb.appendField("QSO_DATE", datePart)
        if (timePart.length >= 4) sb.appendField("TIME_ON", timePart.take(4))

        // Frequency in MHz for ADIF if available
        val khz = qso.frequency.replace(',', '.').toDoubleOrNull()
        if (khz != null && khz > 0) {
            sb.appendField("FREQ", String.format(java.util.Locale.US, "%.4f", khz / 1000.0))
        }

        if (qso.band.isNotEmpty()) sb.appendField("BAND", qso.band.lowercase())
        val mode = qso.mode.uppercase()
        val parentMode = SUBMODES[mode]
        if (parentMode != null) {
            sb.appendField("MODE", parentMode)
            sb.appendField("SUBMODE", mode)
        } else {
            sb.appendField("MODE", mode)
        }
        if (qso.rstSent.isNotEmpty()) sb.appendField("RST_SENT", qso.rstSent)
        if (qso.rstRcvd.isNotEmpty()) sb.appendField("RST_RCVD", qso.rstRcvd)
        if (qso.name.isNotEmpty()) sb.appendField("NAME", qso.name)
        if (qso.qth.isNotEmpty()) sb.appendField("QTH", qso.qth)
        if (qso.gridSquare.isNotEmpty()) sb.appendField("GRIDSQUARE", qso.gridSquare.uppercase())
        qso.dxcc?.let { sb.appendField("DXCC", it.toString()) }
        if (qso.country.isNotEmpty()) sb.appendField("COUNTRY", qso.country)
        val ref = qso.huntedRef.uppercase()
        // W pliku aktywacji obiekt korespondenta tylko z tego samego programu (inaczej to nie park–park)
        when (ParkRefs.program(ref).takeIf { activation == null || it == activation.program }) {
            ParkProgram.WWFF -> {
                sb.appendField("WWFF_REF", ref)
                sb.appendField("SIG", "WWFF")
                sb.appendField("SIG_INFO", ref)
            }
            ParkProgram.POTA -> {
                sb.appendField("POTA_REF", ref)
                sb.appendField("SIG", "POTA")
                sb.appendField("SIG_INFO", ref)
            }
            null -> Unit
        }
        val myRefs = activation?.let { listOf(it.ref) } ?: if (withUploadStatus) ParkRefs.split(qso.myRef) else emptyList()
        for ((program, refs) in myRefs.groupBy { ParkRefs.program(it) }) {
            if (program != null) sb.appendField("MY_${program.name}_REF", refs.joinToString(","))
        }
        myRefs.firstOrNull { ParkRefs.program(it) != null }?.let {
            sb.appendField("MY_SIG", ParkRefs.program(it)!!.name)
            sb.appendField("MY_SIG_INFO", it)
        }
        if (qso.comment.isNotEmpty()) sb.appendField("COMMENT", qso.comment)
        if (!stationCallsign.isNullOrBlank() && stationCallsign != "NOCALL") {
            sb.appendField("STATION_CALLSIGN", stationCallsign.uppercase())
        }
        if (withUploadStatus) {
            if (qso.qrzUploaded) sb.appendField("QRZCOM_QSO_UPLOAD_STATUS", "Y")
            else if (qso.qrzModified) sb.appendField("QRZCOM_QSO_UPLOAD_STATUS", "M")
            if (qso.eqslUploaded) sb.appendField("EQSL_QSL_SENT", "Y")
            if (qso.eqslConfirmed) sb.appendField("EQSL_QSL_RCVD", "Y")
            if (qso.lotwConfirmed) sb.appendField("LOTW_QSL_RCVD", "Y")
        }
        sb.append("<EOR>")
        return sb.toString()
    }

    // Długość pola liczona jest z wartości po konwersji, więc nie może się rozjechać z treścią
    private fun StringBuilder.appendField(name: String, value: String): StringBuilder {
        val ascii = toAscii(value)
        return append('<').append(name).append(':').append(ascii.length).append('>').append(ascii).append(' ')
    }

    // Plik .adi dopuszcza tylko ASCII (pola *_INTL istnieją wyłącznie w formacie ADX),
    // dlatego polskie znaki zamieniamy na ich odpowiedniki bez ogonków
    internal fun toAscii(value: String): String {
        val withoutL = value.replace('ł', 'l').replace('Ł', 'L')
        val decomposed = Normalizer.normalize(withoutL, Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("\\p{Mn}+"), "")
            .map { if (it.code in 32..126) it else ' ' }
            .joinToString("")
    }
}
