package io.github.sp3wro.hamradiotoolkit.data.meteors

import androidx.annotation.StringRes
import io.github.sp3wro.hamradiotoolkit.R
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.floor
import kotlin.math.sin

/**
 * Rój meteorów z listy roboczej IMO (International Meteor Organization).
 * Maksimum podane jako długość ekliptyczna Słońca [peakSolarLongitude] (λ☉, J2000) – z niej liczona jest
 * data maksimum w danym roku (przesuwa się o kilka godzin z roku na rok). Początek i koniec aktywności
 * to daty kalendarzowe z listy IMO. [zhr] = null – aktywność zmienna (np. Drakonidy, Bootydy czerwcowe).
 * [daytime] – rój dzienny: radiant blisko Słońca, wizualnie niewidoczny, ale słyszalny w meteor scatter.
 */
data class MeteorShower(
    val id: String,
    @StringRes val nameRes: Int,
    val startMonth: Int,
    val startDay: Int,
    val endMonth: Int,
    val endDay: Int,
    val peakSolarLongitude: Double,
    val zhr: Int?,
    val velocityKmS: Int,
    val radiantRa: Int,
    val radiantDec: Int,
    val daytime: Boolean = false,
    val parentBody: String? = null
) {
    /** Duże roje – najlepsze do łączności meteor scatter. */
    val isMajor: Boolean get() = (zhr ?: 0) >= 50
}

/** Aktywność roju w konkretnym roku (czasy UTC w ms). [endMs] – koniec (wyłącznie). */
data class ShowerOccurrence(val shower: MeteorShower, val startMs: Long, val peakMs: Long, val endMs: Long) {
    fun isActive(nowMs: Long) = nowMs in startMs until endMs
    val key: String get() = "${shower.id}_${Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = peakMs }.get(Calendar.YEAR)}"
}

object MeteorShowers {
    private const val DAY_MS = 86_400_000L

    /** Lista robocza IMO (roje widoczne z Europy i najsilniejsze roje dzienne). */
    val all: List<MeteorShower> = listOf(
        MeteorShower("QUA", R.string.met_qua, 12, 28, 1, 12, 283.15, 80, 41, 230, 49, parentBody = "2003 EH1"),
        MeteorShower("LYR", R.string.met_lyr, 4, 14, 4, 30, 32.32, 18, 49, 271, 34, parentBody = "C/1861 G1 (Thatcher)"),
        MeteorShower("ETA", R.string.met_eta, 4, 19, 5, 28, 45.5, 50, 66, 338, -1, parentBody = "1P/Halley"),
        MeteorShower("ARI", R.string.met_ari, 5, 14, 6, 24, 76.6, 30, 38, 44, 24, daytime = true),
        MeteorShower("ZPE", R.string.met_zpe, 5, 20, 7, 5, 78.6, 20, 29, 62, 23, daytime = true),
        MeteorShower("JBO", R.string.met_jbo, 6, 22, 7, 2, 95.7, null, 18, 224, 48, parentBody = "7P/Pons-Winnecke"),
        MeteorShower("BTA", R.string.met_bta, 6, 5, 7, 17, 96.7, 10, 29, 86, 19, daytime = true, parentBody = "2P/Encke"),
        MeteorShower("CAP", R.string.met_cap, 7, 3, 8, 15, 127.0, 5, 23, 307, -10, parentBody = "169P/NEAT"),
        MeteorShower("SDA", R.string.met_sda, 7, 12, 8, 23, 127.0, 25, 41, 340, -16, parentBody = "96P/Machholz"),
        MeteorShower("PER", R.string.met_per, 7, 17, 8, 24, 140.0, 100, 59, 48, 58, parentBody = "109P/Swift-Tuttle"),
        MeteorShower("AUR", R.string.met_aur, 8, 28, 9, 5, 158.6, 6, 66, 91, 39, parentBody = "C/1911 N1 (Kiess)"),
        MeteorShower("SPE", R.string.met_spe, 9, 5, 9, 21, 166.7, 5, 64, 48, 40),
        MeteorShower("DSX", R.string.met_dsx, 9, 9, 10, 9, 184.3, 5, 32, 152, 0, daytime = true),
        MeteorShower("DRA", R.string.met_dra, 10, 6, 10, 10, 195.4, null, 20, 262, 54, parentBody = "21P/Giacobini-Zinner"),
        MeteorShower("STA", R.string.met_sta, 9, 10, 11, 20, 197.0, 5, 27, 32, 9, parentBody = "2P/Encke"),
        MeteorShower("ORI", R.string.met_ori, 10, 2, 11, 7, 208.0, 20, 66, 95, 16, parentBody = "1P/Halley"),
        MeteorShower("NTA", R.string.met_nta, 10, 20, 12, 10, 230.0, 5, 29, 58, 22, parentBody = "2P/Encke"),
        MeteorShower("LEO", R.string.met_leo, 11, 6, 11, 30, 235.27, 15, 71, 152, 22, parentBody = "55P/Tempel-Tuttle"),
        MeteorShower("HYD", R.string.met_hyd, 12, 3, 12, 20, 256.3, 7, 58, 125, 2),
        MeteorShower("GEM", R.string.met_gem, 12, 4, 12, 20, 262.2, 150, 35, 112, 33, parentBody = "3200 Phaethon"),
        MeteorShower("URS", R.string.met_urs, 12, 17, 12, 26, 270.7, 10, 33, 217, 76, parentBody = "8P/Tuttle")
    )

    fun byId(id: String): MeteorShower? = all.firstOrNull { it.id.equals(id, ignoreCase = true) }

    /**
     * Długość ekliptyczna Słońca (stopnie, równonoc J2000 – jak w kalendarzu IMO) w chwili [timeMs].
     * Algorytm niskiej dokładności z Astronomical Almanac (błąd ~0,01°, czyli kilkanaście minut).
     */
    fun solarLongitude(timeMs: Long): Double {
        val n = timeMs / DAY_MS.toDouble() + 2440587.5 - 2451545.0 // dni od J2000.0
        val meanLongitude = 280.460 + 0.9856474 * n
        val meanAnomaly = Math.toRadians(357.528 + 0.9856003 * n)
        val ofDate = meanLongitude + 1.915 * sin(meanAnomaly) + 0.020 * sin(2 * meanAnomaly)
        // Precesja: przejście z równonocy daty na J2000.0 (1,397° na stulecie)
        val j2000 = ofDate - 1.397 * (n / 36525.0)
        return normalize(j2000)
    }

    /** Chwila (ms UTC) w roku [year], w której Słońce osiąga długość [longitude]. */
    fun timeOfSolarLongitude(longitude: Double, year: Int): Long {
        val yearStart = utc(year, 1, 1)
        var t = yearStart + (normalize(longitude - solarLongitude(yearStart)) / 0.98565 * DAY_MS).toLong()
        repeat(4) {
            val diff = normalize(longitude - solarLongitude(t) + 180.0) - 180.0
            t += (diff / 0.98565 * DAY_MS).toLong()
        }
        return t
    }

    /** Aktywność roju z maksimum w roku [year]. */
    fun occurrence(shower: MeteorShower, year: Int): ShowerOccurrence {
        val peak = timeOfSolarLongitude(shower.peakSolarLongitude, year)
        var start = utc(year, shower.startMonth, shower.startDay)
        if (start > peak) start = utc(year - 1, shower.startMonth, shower.startDay)
        var end = utc(year, shower.endMonth, shower.endDay) + DAY_MS
        if (end < peak) end = utc(year + 1, shower.endMonth, shower.endDay) + DAY_MS
        return ShowerOccurrence(shower, start, peak, end)
    }

    /**
     * Najbliższa aktywność każdego roju (trwająca albo następna), posortowana po początku aktywności.
     * Roje, które zaczną się później niż za [horizonDays] dni, są pomijane.
     */
    fun upcoming(nowMs: Long, horizonDays: Int = 366): List<ShowerOccurrence> {
        val year = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = nowMs }.get(Calendar.YEAR)
        return all.mapNotNull { shower ->
            (year - 1..year + 1).map { occurrence(shower, it) }
                .filter { it.endMs > nowMs }
                .minByOrNull { it.startMs }
        }.filter { it.startMs < nowMs + horizonDays * DAY_MS }
            .sortedBy { it.startMs }
    }

    private fun normalize(degrees: Double): Double = degrees - 360.0 * floor(degrees / 360.0)

    private fun utc(year: Int, month: Int, day: Int): Long =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month - 1, day, 0, 0, 0)
        }.timeInMillis
}
