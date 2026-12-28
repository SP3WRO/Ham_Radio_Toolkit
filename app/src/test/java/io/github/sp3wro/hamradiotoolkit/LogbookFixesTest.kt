package io.github.sp3wro.hamradiotoolkit

import io.github.sp3wro.hamradiotoolkit.background.UpcomingPass
import io.github.sp3wro.hamradiotoolkit.data.model.QsoEntry
import io.github.sp3wro.hamradiotoolkit.data.model.calculateBandFromFreq
import io.github.sp3wro.hamradiotoolkit.data.model.isValidQsoDateTime
import io.github.sp3wro.hamradiotoolkit.data.model.normalizeFrequencyKhz
import io.github.sp3wro.hamradiotoolkit.utils.AdifGenerator
import io.github.sp3wro.hamradiotoolkit.utils.AdifParser
import io.github.sp3wro.hamradiotoolkit.widget.WidgetSize
import io.github.sp3wro.hamradiotoolkit.widget.WidgetUpdateWorker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class LogbookFixesTest {
    private val qso = QsoEntry(
        id = "1", callsign = "SP3ABC", datetimeUtc = "2026-10-20 18:45", frequency = "14195",
        band = "20m", mode = "SSB", rstSent = "59", rstRcvd = "59"
    )

    @Test
    fun frequencyInMhzIsStoredInKhz() {
        assertEquals("14195", normalizeFrequencyKhz("14.195"))
        assertEquals("10489550", normalizeFrequencyKhz("10489,55"))
        assertEquals("7185.5", normalizeFrequencyKhz("7185,5"))
        assertEquals("10120", normalizeFrequencyKhz("10120")) // 30 m, a nie 10 GHz
        assertEquals("27185", normalizeFrequencyKhz("27185"))
        assertEquals("", calculateBandFromFreq("27185"))
    }

    @Test
    fun dateValidation() {
        assertTrue(isValidQsoDateTime("2028-02-29 23:59"))
        for (bad in listOf("2026-02-29 10:00", "2026-13-01 10:00", "2026-10-20 24:00", "2026-10-20", "20.10.2026 18:45", "2026-10-20 8:45"))
            assertFalse(bad, isValidQsoDateTime(bad))
    }

    @Test
    fun uploadStatusSurvivesFileButIsNotSentToServices() {
        val logs = listOf(qso.copy(qrzUploaded = true, eqslUploaded = true), qso.copy(id = "2", qrzModified = true), qso)
        val back = AdifParser.parse(AdifGenerator.generateAdif(logs)).entries
        assertEquals(listOf(true, false, false), back.map { it.qrzUploaded })
        assertEquals(listOf(false, true, false), back.map { it.qrzModified })
        assertEquals(listOf(true, false, false), back.map { it.eqslUploaded })
        assertFalse(AdifGenerator.record(logs[0]).contains("QRZCOM"))
    }

    @Test
    fun editedQsoReturnsToUploadQueue() {
        val sent = qso.copy(qrzUploaded = true, eqslUploaded = true)
        val edited = qso.copy(rstRcvd = "57").afterEditOf(sent)
        assertFalse(edited.qrzUploaded || edited.eqslUploaded)
        assertTrue(edited.qrzModified)
        // Zapis bez zmian (najwyżej uzupełniony kraj) nie powoduje ponownej wysyłki
        assertTrue(qso.copy(dxcc = 269, country = "Poland").afterEditOf(sent).qrzUploaded)
        // Nigdy niewysłane po poprawce jest zwykłym nowym QSO
        assertFalse(qso.copy(rstRcvd = "57").afterEditOf(qso).qrzModified)
    }

    private val head = "x<EOH><CALL:6>SP3ABC<QSO_DATE:8>20261020<TIME_ON:4>1845<BAND:3>20m<MODE:3>SSB"

    @Test
    fun adifLengthInBytesOrCharacters() {
        for ((length, qthLength) in listOf(9 to 7, 6 to 4)) for (separator in listOf("", " ", "\n")) { // Żółwin: 9 bajtów, 6 znaków
            val e = AdifParser.parse("$head<NAME:$length>Żółwin$separator<QTH:$qthLength>Łódź$separator<GRIDSQUARE:6>JO91RS<EOR>").entries.single()
            assertEquals("długość $length", "Żółwin", e.name)
            assertEquals("Łódź", e.qth)
            assertEquals("JO91RS", e.gridSquare)
        }
    }

    @Test
    fun adifEncodings() {
        val text = "$head<NAME:6>Żółwin<QTH:4>Łódź<EOR>"
        for (charset in listOf(Charsets.UTF_8, Charset.forName("windows-1250"))) {
            val e = AdifParser.parse(AdifParser.decode(text.toByteArray(charset))).entries.single()
            assertEquals("Żółwin", e.name)
            assertEquals("Łódź", e.qth)
        }
        assertEquals("abc", AdifParser.decode("\uFEFFabc".toByteArray()))
    }

    @Test
    fun adifWithImpossibleDateIsSkipped() {
        assertEquals(1, AdifParser.parse(head.replace("20261020", "20261340") + "<EOR>").skipped)
    }

    @Test
    fun widgetLayoutChoiceAndTexts() {
        assertEquals(WidgetSize.TINY, WidgetSize.fitting(110, 40))
        assertEquals(WidgetSize.SMALL, WidgetSize.fitting(150, 200))
        assertEquals(WidgetSize.MEDIUM, WidgetSize.fitting(250, 110))
        assertEquals(WidgetSize.ROOMY, WidgetSize.fitting(312, 174))
        assertEquals(WidgetSize.LARGE, WidgetSize.fitting(300, 220))
        assertEquals("80–40 m", WidgetUpdateWorker.shortBandName("80m-40m"))
        val now = 1_800_000_000_000L
        assertTrue(WidgetUpdateWorker.dataTime(now - 3_600_000, now).contains(":"))
        assertFalse(WidgetUpdateWorker.dataTime(now - 90_000_000, now).contains(":"))
        assertTrue(WidgetUpdateWorker.passLine(UpcomingPass("ISS", now, now + 600_000, 61.6), now).matches(Regex("ISS  \\d.*")))
        assertFalse(WidgetUpdateWorker.passLine(UpcomingPass("ISS", now + 86_400_000, now + 87_000_000, 61.6), now).matches(Regex("ISS  \\d.*")))
    }
}
