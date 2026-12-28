package io.github.sp3wro.hamradiotoolkit

import io.github.sp3wro.hamradiotoolkit.background.ContestReminders
import io.github.sp3wro.hamradiotoolkit.background.DxAlertReason
import io.github.sp3wro.hamradiotoolkit.background.DxAlertRules
import io.github.sp3wro.hamradiotoolkit.background.QuietHours
import io.github.sp3wro.hamradiotoolkit.data.contests.ContestEntry
import io.github.sp3wro.hamradiotoolkit.data.contests.ContestMode
import io.github.sp3wro.hamradiotoolkit.data.contests.ContestSource
import io.github.sp3wro.hamradiotoolkit.data.model.QsoEntry
import io.github.sp3wro.hamradiotoolkit.data.network.QslDownloadClient
import io.github.sp3wro.hamradiotoolkit.data.preferences.ContestReminder
import io.github.sp3wro.hamradiotoolkit.data.preferences.DxAlertSettings
import io.github.sp3wro.hamradiotoolkit.data.repository.WorkedSlot
import io.github.sp3wro.hamradiotoolkit.utils.Activations
import io.github.sp3wro.hamradiotoolkit.utils.AdifGenerator
import io.github.sp3wro.hamradiotoolkit.utils.AdifParser
import io.github.sp3wro.hamradiotoolkit.utils.LogStatistics
import io.github.sp3wro.hamradiotoolkit.utils.ParkProgram
import io.github.sp3wro.hamradiotoolkit.utils.ParkRefs
import io.github.sp3wro.hamradiotoolkit.utils.QslMatcher
import io.github.sp3wro.hamradiotoolkit.utils.QslRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class NewFeaturesTest {
    private fun qso(id: String, call: String = "DL1ABC", time: String = "2026-10-20 18:45", band: String = "20m", mode: String = "SSB",
                    dxcc: Int? = 230, myRef: String = "", hunted: String = "") =
        QsoEntry(id, call, time, "", band, mode, "59", "59", dxcc = dxcc, myRef = myRef, huntedRef = hunted)

    // ---------------------------------------------------------------- potwierdzenia

    private fun qsl(call: String = "DL1ABC", time: String = "2026-10-20 18:45", band: String = "20m", mode: String = "SSB") =
        QslRecord(call, time, band, mode, LogStatistics.modeGroup(mode))

    @Test
    fun confirmationNeedsCallBandAndTime() {
        val logs = listOf(qso("1"))
        assertEquals(setOf("1"), QslMatcher.match(logs, listOf(qsl(time = "2026-10-20 19:15")), false))
        for (other in listOf(qsl(time = "2026-10-20 19:16"), qsl(call = "DL1ABD"), qsl(band = "40m"), qsl(time = "2026-10-21 18:45")))
            assertTrue(other.toString(), QslMatcher.match(logs, listOf(other), false).isEmpty())
        // Przez północ
        assertEquals(setOf("1"), QslMatcher.match(listOf(qso("1", time = "2026-10-20 23:58")), listOf(qsl(time = "2026-10-21 00:03")), false))
    }

    @Test
    fun modeIsStrictForEqslAndTieBreakerForLotw() {
        val logs = listOf(qso("ssb"), qso("cw", time = "2026-10-20 18:47", mode = "CW"))
        assertEquals(setOf("cw"), QslMatcher.match(logs, listOf(qsl(mode = "CW")), false))
        val digi = listOf(qsl(mode = "FT8"))
        assertTrue(QslMatcher.match(logs, digi, true).isEmpty())
        assertEquals(1, QslMatcher.match(listOf(qso("ssb")), digi, false).size)
    }

    @Test
    fun parsesLotwReport() {
        val body = "ARRL Logbook of the World Status Report\n<PROGRAMID:4>LoTW\n<APP_LoTW_LASTQSL:19>2026-10-24 09:01:02\n\n<APP_LoTW_NUMREC:1>1\n\n<eoh>\n\n" +
            "<CALL:6>DL1ABC\n<BAND:3>20M\n<FREQ:8>14.07400\n<MODE:4>MFSK\n<SUBMODE:3>FT4\n<APP_LoTW_MODEGROUP:4>DATA\n<QSO_DATE:8>20261020\n<TIME_ON:6>184500\n<QSL_RCVD:1>Y\n<eor>\n<APP_LoTW_EOF>"
        val result = QslDownloadClient.parseLotw(body)
        assertEquals("2026-10-24 09:01:02", result.since)
        assertEquals(listOf(QslRecord("DL1ABC", "2026-10-20 18:45", "20m", "FT4", "DIGI")), result.records)
        // Strona HTML zamiast pliku = błąd, nigdy "zero potwierdzeń"
        assertThrows(IOException::class.java) { QslDownloadClient.parseLotw("<html>Username/password incorrect</html>") }
    }

    @Test
    fun findsEqslFile() {
        assertEquals("../downloadedfiles/AB12.adi", QslDownloadClient.eqslFileLink(
            "Your ADIF log file has been built<br><A HREF=\"../downloadedfiles/AB12.adi\">.ADI file</A> <A HREF=\"../downloadedfiles/AB12.txt\">"))
        assertNull(QslDownloadClient.eqslFileLink("<b>You have no log entries</b>"))
        assertThrows(IOException::class.java) { QslDownloadClient.eqslFileLink("<b>Error: No such Username/Password found</b>") }
        assertTrue(QslMatcher.parse("x<EOH><CALL:6>SP-123<QSO_DATE:8>20261020<TIME_ON:4>1845<BAND:3>20m<MODE:3>SSB<APP_EQSL_SWL:1>Y<EOR>").isEmpty())
    }

    @Test
    fun confirmedCountriesInStatistics() {
        val stats = LogStatistics.compute(listOf(
            qso("1").copy(lotwConfirmed = true), qso("2", band = "40m"), qso("3", call = "OK1AA", dxcc = 503).copy(eqslConfirmed = true)))
        assertEquals(listOf(2, 1, 1), listOf(stats.dxccCount, stats.dxccLotw, stats.dxccEqsl))
        assertEquals(mapOf("20m" to 1), stats.dxccLotwPerBand)
    }

    @Test
    fun confirmationSurvivesEditOnlyForTheSameContact() {
        val confirmed = qso("1").copy(lotwConfirmed = true)
        assertTrue(qso("1").copy(comment = "x").afterEditOf(confirmed).lotwConfirmed)
        assertFalse(qso("1", band = "40m").afterEditOf(confirmed).lotwConfirmed)
        // Dopisanie własnego obiektu nie wysyła QSO ponownie
        assertTrue(qso("1", myRef = "SP-0012").afterEditOf(qso("1").copy(qrzUploaded = true)).qrzUploaded)
    }

    // ---------------------------------------------------------------- aktywacje

    @Test
    fun activationCounting() {
        val ref = "SP-0012,SPFF-0001"
        val logs = listOf(
            qso("1", "SP1A", "2026-10-20 10:00", myRef = ref), qso("2", "SP1A", "2026-10-20 10:05", myRef = ref), // powtórka
            qso("3", "SP1A", "2026-10-20 10:06", mode = "CW", myRef = ref),
            qso("4", "SP1B", "2026-10-20 10:07", myRef = ref, hunted = "SP-0099"),
            qso("5", "SP1A", "2026-10-21 10:00", myRef = ref), qso("6", "SP1C")
        )
        val all = Activations.fromLog(logs)
        val pota = all.filter { it.program == ParkProgram.POTA }
        assertEquals(listOf("2026-10-21" to 1, "2026-10-20" to 3), pota.map { it.date to it.progress })
        assertEquals(listOf(4, 3), all.filter { it.program == ParkProgram.WWFF }.map { it.progress }) // WWFF się sumuje
        assertEquals(1, pota.last().parkToPark)
        assertEquals(listOf(0, 4), Activations.current(logs, ref, "2026-10-22").map { it.progress })
        assertTrue(Activations.isDupe(logs, "SP-0012", "2026-10-21", "20m", "ssb"))
        assertFalse(Activations.isDupe(logs, "SP-0012", "2026-10-22", "20m", "SSB"))
        assertFalse(Activations.isDupe(logs, "SP-0013", "2026-10-21", "20m", "SSB"))
        assertEquals("SP3WRO_P@SP-0012-20261020.adi", Activations.fileName("SP3WRO/P", pota.last()))
    }

    @Test
    fun activationAdif() {
        val log = listOf(qso("1", myRef = "SP-0012,SPFF-0001", hunted = "SPFF-0002").copy(lotwConfirmed = true))
        val pota = AdifGenerator.generateActivation(Activations.fromLog(log).first { it.ref == "SP-0012" }, "SP3WRO/P")
        assertTrue(pota.contains("<MY_SIG:4>POTA <MY_SIG_INFO:7>SP-0012 "))
        assertTrue(pota.contains("<STATION_CALLSIGN:8>SP3WRO/P "))
        assertFalse(pota.contains("SPFF")) // obiekty WWFF nie trafiają do pliku POTA
        val back = AdifParser.parse(AdifGenerator.generateAdif(log)).entries.single()
        assertEquals("SP-0012,SPFF-0001", back.myRef)
        assertTrue(back.lotwConfirmed)
        assertFalse(AdifGenerator.record(log[0]).contains("MY_"))
        assertTrue(ParkRefs.isValidList("sp-0012 spff-0001"))
        assertFalse(ParkRefs.isValidList("SP-0012, park"))
    }

    // ---------------------------------------------------------------- alerty DX

    private val worked = setOf(WorkedSlot(230, "20m", "SSB"))

    @Test
    fun dxAlertReasons() {
        val all = DxAlertSettings(newCountry = true, newBand = true, newMode = true, calls = setOf("HF0*", "3Y0K"))
        fun reason(call: String, dxcc: Int?, band: String, mode: String, s: DxAlertSettings = all, w: Set<WorkedSlot> = worked) =
            DxAlertRules.reason(call, dxcc, band, mode, w, s)
        assertEquals(DxAlertReason.NEW_COUNTRY, reason("OK1AA", 503, "20m", "PHONE"))
        assertEquals(DxAlertReason.NEW_BAND, reason("DL1A", 230, "40m", "PHONE"))
        assertEquals(DxAlertReason.NEW_MODE, reason("DL1A", 230, "20m", "CW"))
        assertNull(reason("DL1A", 230, "20m", "PHONE"))
        assertEquals(DxAlertReason.WATCHED_CALL, reason("3Y0K/P", null, "20m", "CW"))
        assertEquals(DxAlertReason.WATCHED_CALL, reason("HF0POL", 241, "20m", "CW", w = emptySet()))
        assertNull(reason("OK1AA", 503, "20m", "PHONE", w = emptySet()))
        assertNull(reason("OK1AA", 503, "20m", "PHONE", all.copy(newCountry = false)))
        assertNull(reason("3Y0K", null, "20m", "CW", all.copy(bands = setOf("40m"))))
        assertNull(reason("OK1AA", 503, "20m", "PHONE", all.copy(modes = setOf("CW"))))
    }

    @Test
    fun dxAlertInput() {
        assertEquals("DIGI", DxAlertRules.modeGroup(14074.8, ""))
        assertEquals("CW", DxAlertRules.modeGroup(14074.8, "CW up 1"))
        assertEquals("PHONE", DxAlertRules.modeGroup(14195.0, ""))
        assertEquals(setOf("3Y0K", "HF0*"), DxAlertRules.parseCalls(" 3y0k, hf0* "))
        assertTrue(DxAlertRules.areValidCalls("3Y0K, HF0*, SP3ABC/P"))
        assertFalse(DxAlertRules.areValidCalls("*"))
        assertFalse(DxAlertRules.areValidCalls("SP*3"))
    }

    @Test
    fun quietHoursAcrossMidnight() {
        val night = QuietHours(22, 7)
        assertEquals(listOf(true, true, true, false, false), listOf(22, 0, 6, 7, 21).map { night.contains(it) })
        assertEquals(listOf(false, true, false), listOf(12, 13, 15).map { QuietHours(13, 15).contains(it) })
    }

    // ---------------------------------------------------------------- zawody

    private val hour = 3_600_000L

    @Test
    fun contestReminderPlan() {
        val now = 1_800_000_000_000L
        val a = ContestReminder("a", "SP DX", now + 2 * hour, now + 26 * hour)
        val far = ContestReminder("b", "Far", now + 100 * hour, now + 110 * hour)
        val plan = ContestReminders.plan(listOf(a, far), listOf(a.copy(key = "other") to setOf("CW")), setOf(15, 60, 1440), now, now + 36 * hour)
        assertEquals(listOf(60, 15), plan.map { it.leadMinutes }) // doba przed startem już minęła
        assertTrue(plan.all { it.groups.isEmpty() }) // zaznaczone ręcznie, więc bez drugiego alarmu z automatu
    }

    @Test
    fun automaticContests() {
        fun c(name: String, start: Long, polish: Boolean = false, original: String? = null) =
            ContestEntry(name, start, start + hour, ContestSource.SP9CXN, polish = polish, modes = setOf(ContestMode.CW), originalName = original)
        val week = 7 * 24 * hour
        val entries = listOf(c("SP", 0, polish = true), c("DX", 0), c("Regional", 0, original = "X")) + (0..3).map { c("Weekly", it * week) }
        assertEquals(listOf("SP"), ContestReminders.automatic(entries, setOf("POLISH")).map { it.first.name })
        assertEquals(listOf("SP", "DX"), ContestReminders.automatic(entries, setOf("CW")).map { it.first.name })
        assertTrue(ContestReminders.automatic(entries, emptySet()).isEmpty())
    }
}
