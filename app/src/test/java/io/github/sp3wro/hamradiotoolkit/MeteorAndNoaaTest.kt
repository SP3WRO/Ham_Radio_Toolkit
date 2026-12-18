package io.github.sp3wro.hamradiotoolkit

import io.github.sp3wro.hamradiotoolkit.background.MeteorShowerReminders
import io.github.sp3wro.hamradiotoolkit.background.NoaaAlertKind
import io.github.sp3wro.hamradiotoolkit.background.NoaaStormTopic
import io.github.sp3wro.hamradiotoolkit.background.ShowerReminder
import io.github.sp3wro.hamradiotoolkit.background.SpaceWeather
import io.github.sp3wro.hamradiotoolkit.data.meteors.MeteorShowers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

class MeteorAndNoaaTest {
    private val utc = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    private fun t(s: String) = utc.parse(s)!!.time
    private val hour = 3600_000L

    @Test
    fun peakTimes_matchImoCalendar() {
        // Maksima z kalendarzy IMO (λ☉ J2000): Perseidy 2025 – 12.08 ok. 20 UT, Kwadrantydy 2026 – 3.01 ok. 21 UT
        val per = MeteorShowers.occurrence(MeteorShowers.byId("PER")!!, 2025)
        assertTrue(abs(per.peakMs - t("2025-08-12 20:00")) < 3 * hour)
        val qua = MeteorShowers.occurrence(MeteorShowers.byId("QUA")!!, 2026)
        assertTrue(abs(qua.peakMs - t("2026-01-03 21:00")) < 3 * hour)
        // Kwadrantydy zaczynają się w grudniu poprzedniego roku
        assertEquals(t("2025-12-28 00:00"), qua.startMs)
        assertEquals(t("2026-01-13 00:00"), qua.endMs)
    }

    @Test
    fun solarLongitude_roundTrip() {
        for (shower in MeteorShowers.all) {
            val peak = MeteorShowers.timeOfSolarLongitude(shower.peakSolarLongitude, 2027)
            val diff = abs(MeteorShowers.solarLongitude(peak) - shower.peakSolarLongitude)
            assertTrue("${shower.id}: $diff", diff < 0.001 || abs(diff - 360) < 0.001)
            val occurrence = MeteorShowers.occurrence(shower, 2027)
            assertTrue(shower.id, occurrence.startMs <= occurrence.peakMs && occurrence.peakMs < occurrence.endMs)
        }
    }

    @Test
    fun upcoming_inDecember() {
        val now = t("2026-12-18 12:00")
        val list = MeteorShowers.upcoming(now)
        val ids = list.map { it.shower.id }
        // Geminidy jeszcze trwają (do 20.12), Ursydy i Kwadrantydy 2027 nadchodzą, każdy rój raz
        assertTrue(ids.containsAll(listOf("GEM", "URS", "QUA", "PER")))
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(list.first { it.shower.id == "GEM" }.isActive(now))
        val qua = list.first { it.shower.id == "QUA" }
        assertTrue(abs(qua.peakMs - t("2027-01-04 03:00")) < 6 * hour)
        assertEquals(list.sortedBy { it.startMs }, list)
    }

    @Test
    fun reminders_startAndPeakWindows() {
        val urs = MeteorShowers.occurrence(MeteorShowers.byId("URS")!!, 2026) // 17–26.12, maksimum 22.12
        assertTrue(MeteorShowerReminders.due(urs, t("2026-12-14 12:00")).isEmpty())
        assertEquals(listOf(ShowerReminder.START), MeteorShowerReminders.due(urs, t("2026-12-15 12:00")))
        assertEquals(listOf(ShowerReminder.PEAK), MeteorShowerReminders.due(urs, urs.peakMs - 20 * hour))
        assertTrue(MeteorShowerReminders.due(urs, urs.peakMs + 12 * hour).isEmpty())
    }

    @Test
    fun stormAlerts_latestPerProductAndTopics() {
        val body = """[
          {"product_id":"A20F","issue_datetime":"2026-12-18 14:57:31.720","message":"Space Weather Message Code: WATA20\r\nSerial Number: 1145\r\nIssue Time: 2026 Dec 18 1457 UTC\r\n\r\nWATCH: Geomagnetic Storm Category G1 Predicted \r\nHighest Storm Level Predicted by Day:\r\nDec 19:  None (Below G1)   Dec 20:  G1 (Minor)   Dec 21:  G1 (Minor)   \r\nTHIS SUPERSEDES ANY/ALL PRIOR WATCHES IN EFFECT\r\nComment: Added G1 watch for 21 Dec.\r\n\r\nNOAA Space Weather Scale descriptions can be found at\r\nwww.swpc.noaa.gov/noaa-scales-explanation"},
          {"product_id":"A20F","issue_datetime":"2026-12-18 14:57:25.647","message":"CANCEL WATCH: Geomagnetic Storm Category G1 Predicted \r\nCancel Serial Number: 1143"},
          {"product_id":"K05W","issue_datetime":"2026-12-17 19:25:00.000","message":"WARNING: Geomagnetic K-index of 5 expected \r\nValid From: 2026 Dec 17 1925 UTC\r\nValid To: 2026 Dec 18 0300 UTC\r\nWarning Condition: Onset\r\nNOAA Scale: G1 - Minor"},
          {"product_id":"EF3A","issue_datetime":"2026-12-17 17:33:00.000","message":"ALERT: Electron 2MeV Integral Flux exceeded 1,000pfu"},
          {"product_id":"XM5S","issue_datetime":"2026-12-16 10:00:00.000","message":"SUMMARY: X-ray Event exceeded M5\r\nNOAA Scale: R2 - Moderate"},
          {"product_id":"K04A","issue_datetime":"2026-12-10 12:00:00.000","message":"ALERT: Geomagnetic K-index of 4"}
        ]"""
        val now = t("2026-12-18 16:00")
        val alerts = SpaceWeather.stormAlerts(body, now)
        // Elektrony pominięte, K04A spoza okna 72 h, WATCH zastępuje wcześniejsze odwołanie
        assertEquals(listOf("A20F", "K05W", "XM5S"), alerts.map { it.productId })
        val watch = alerts[0]
        assertEquals(NoaaAlertKind.WATCH, watch.kind)
        assertEquals("G1", watch.level)
        assertTrue(watch.forecast!!.contains("Dec 20:  G1"))
        assertEquals("Added G1 watch for 21 Dec.", watch.comment)
        assertFalse(watch.isExpired(now))
        val warning = alerts[1]
        assertEquals("G1", warning.level)
        assertEquals(t("2026-12-18 03:00"), warning.validToMs)
        assertTrue(warning.isExpired(now))
        assertEquals(NoaaStormTopic.RADIO_BLACKOUT, alerts[2].topic)
        assertEquals("R2", alerts[2].level)
        assertEquals(2, alerts[2].severity)
    }

    @Test
    fun stormAlerts_cancelledProductDropped() {
        val body = """[
          {"product_id":"A20F","issue_datetime":"2026-12-18 14:57:25.647","message":"CANCEL WATCH: Geomagnetic Storm Category G1 Predicted"},
          {"product_id":"A20F","issue_datetime":"2026-12-17 08:37:23.853","message":"WATCH: Geomagnetic Storm Category G1 Predicted"}
        ]"""
        assertTrue(SpaceWeather.stormAlerts(body, t("2026-12-18 16:00")).isEmpty())
    }
}
