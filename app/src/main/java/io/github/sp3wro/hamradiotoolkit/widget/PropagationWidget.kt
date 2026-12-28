package io.github.sp3wro.hamradiotoolkit.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.github.sp3wro.hamradiotoolkit.AppStrings
import io.github.sp3wro.hamradiotoolkit.MainActivity
import io.github.sp3wro.hamradiotoolkit.R
import io.github.sp3wro.hamradiotoolkit.background.BackgroundJobs
import io.github.sp3wro.hamradiotoolkit.background.SatellitePasses
import io.github.sp3wro.hamradiotoolkit.background.TleStore
import io.github.sp3wro.hamradiotoolkit.background.UpcomingPass
import io.github.sp3wro.hamradiotoolkit.data.model.BandCondition
import io.github.sp3wro.hamradiotoolkit.data.model.SolarData
import io.github.sp3wro.hamradiotoolkit.data.network.SolarApi
import io.github.sp3wro.hamradiotoolkit.data.network.SolarStore
import io.github.sp3wro.hamradiotoolkit.data.network.SolarXmlParser
import io.github.sp3wro.hamradiotoolkit.data.preferences.UserPreferencesRepository
import io.github.sp3wro.hamradiotoolkit.data.preferences.dataStore
import io.github.sp3wro.hamradiotoolkit.ui.navigation.DeepLink
import io.github.sp3wro.hamradiotoolkit.utils.UiLocale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import uk.me.g4dpz.satellite.GroundStationPosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PropagationWidgetProvider : AppWidgetProvider() {
    override fun onEnabled(context: Context) {
        BackgroundJobs.scheduleWidget(context)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        BackgroundJobs.scheduleWidget(context)
        BackgroundJobs.refreshWidget(context)
    }

    // Od Androida 12 układ do rozmiaru dobiera launcher; wcześniej trzeba przerysować
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) BackgroundJobs.refreshWidget(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_REFRESH) {
            BackgroundJobs.refreshWidget(context, force = true)
        } else {
            super.onReceive(context, intent)
        }
    }

    override fun onDisabled(context: Context) {
        BackgroundJobs.cancelWidget(context)
    }

    companion object {
        const val ACTION_REFRESH = "io.github.sp3wro.hamradiotoolkit.WIDGET_REFRESH"

        fun widgetIds(context: Context): IntArray = AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, PropagationWidgetProvider::class.java))
    }
}

/** Co mieści się w widżecie: same wskaźniki, tabela pasm, a w wysokim – kilka przelotów i stopka. */
internal enum class WidgetSize(val minWidthDp: Int, val minHeightDp: Int, val passes: Int, val bands: Boolean, val footer: Boolean) {
    TINY(110, 40, 0, false, false),
    SMALL(110, 64, 1, false, false),
    MEDIUM(200, 106, 1, true, false),
    ROOMY(200, 162, 2, true, true),
    LARGE(200, 200, 4, true, true);

    companion object {
        /** Największy wariant, który się zmieści (dla Androida poniżej 12). */
        fun fitting(widthDp: Int, heightDp: Int): WidgetSize =
            values().lastOrNull { widthDp >= it.minWidthDp && heightDp >= it.minHeightDp } ?: TINY
    }
}

class WidgetUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private class Content(val solar: SolarStore.Stored?, val offline: Boolean, val passes: List<UpcomingPass>, val passHint: String, val busy: Boolean = false)

    override suspend fun doWork(): Result {
        val ids = PropagationWidgetProvider.widgetIds(applicationContext)
        if (ids.isEmpty()) return Result.success()
        val force = inputData.getBoolean(KEY_FORCE, false)

        val (passes, hint) = nextPasses()
        if (force) {
            // Dotknięto odświeżania: "…" zamiast godziny pokazuje, że trwa pobieranie
            val stored = withContext(Dispatchers.IO) { SolarStore.load(applicationContext) }
            draw(ids, Content(stored, false, passes, hint, busy = true))
        }
        val (solar, offline) = loadSolar(force)
        draw(ids, Content(solar, offline, passes, hint))
        return Result.success()
    }

    private fun draw(ids: IntArray, content: Content) {
        val manager = AppWidgetManager.getInstance(applicationContext)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val variants = WidgetSize.values().associate { size ->
                SizeF(size.minWidthDp.toFloat(), size.minHeightDp.toFloat()) to render(content, size)
            }
            manager.updateAppWidget(ids, RemoteViews(variants))
        } else {
            for (id in ids) {
                val options = manager.getAppWidgetOptions(id)
                // Wymiary dla pionowego ułożenia ekranu; 0 = launcher ich nie podał
                val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
                val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
                val size = if (width == 0 || height == 0) WidgetSize.MEDIUM else WidgetSize.fitting(width, height)
                manager.updateAppWidget(id, render(content, size))
            }
        }
    }

    /** Dane z kopii, a gdy ma ponad godzinę (albo na żądanie) – z sieci. Drugi element: true = pobranie się nie udało. */
    private suspend fun loadSolar(force: Boolean): Pair<SolarStore.Stored?, Boolean> = withContext(Dispatchers.IO) {
        val stored = SolarStore.load(applicationContext)
        if (!force && stored != null && System.currentTimeMillis() - stored.savedAtMs < SOLAR_MAX_AGE_MS) {
            return@withContext stored to false
        }
        try {
            val raw = SolarApi.create().getSolarDataRaw()
            val data = SolarXmlParser.parse(raw)
            if (!SolarStore.isUsable(data)) return@withContext stored to true
            SolarStore.save(applicationContext, raw, data)
            SolarStore.Stored(data, System.currentTimeMillis()) to false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("WidgetUpdateWorker", "Brak danych hamqsl.com", e)
            stored to true
        }
    }

    /** Najbliższe przeloty obserwowanych satelitów (a bez obserwowanych – ISS) albo podpowiedź, czego brakuje. */
    private suspend fun nextPasses(): Pair<List<UpcomingPass>, String> {
        val prefs = UserPreferencesRepository(applicationContext.dataStore)
        val station = prefs.stationPosition.first() ?: return emptyList<UpcomingPass>() to AppStrings.get(R.string.wdg_no_position)
        TleStore.refreshIfStale(applicationContext)
        val watched = prefs.watchedSatellites.first()
        val passes = withContext(Dispatchers.Default) {
            val tles = TleStore.load(applicationContext)
            val candidates = if (watched.isNotEmpty()) tles.filter { it.name in watched }
            else tles.filter { it.name.startsWith("ISS") }
            val now = System.currentTimeMillis()
            val site = GroundStationPosition(station.lat, station.lon, 100.0)
            candidates.flatMap { SatellitePasses.upcoming(it, site, now, now + 24 * 3600_000L, 5.0) }
                .sortedBy { it.aosMs }.take(WidgetSize.LARGE.passes)
        }
        return passes to if (passes.isEmpty()) AppStrings.get(R.string.wdg_no_passes) else ""
    }

    private fun render(content: Content, size: WidgetSize): RemoteViews {
        val views = RemoteViews(applicationContext.packageName, R.layout.widget_propagation)
        val solar = content.solar
        if (solar != null) {
            views.setTextViewText(R.id.widget_indices, indices(solar.data))
            views.setTextViewText(R.id.widget_time, dataTime(solar.savedAtMs, System.currentTimeMillis()))
            bindBands(views, solar.data.hfConditions)
        } else {
            views.setTextViewText(R.id.widget_time, if (content.offline) "—" else "")
        }

        if (content.busy) views.setTextViewText(R.id.widget_time, "…")

        val visibleIf = { shown: Boolean -> if (shown) View.VISIBLE else View.GONE }
        views.setViewVisibility(R.id.widget_bands, visibleIf(size.bands))
        views.setViewVisibility(R.id.widget_satellite, visibleIf(size.passes > 0))
        views.setViewVisibility(R.id.widget_updated, visibleIf(size.footer))
        // Godzina danych tylko raz: w stopce, a bez niej – u góry ("…" podczas odświeżania zawsze u góry)
        views.setViewVisibility(R.id.widget_time, visibleIf(!size.footer || content.busy))

        if (size.footer) {
            // Wyższy widżet: więcej światła między wierszami tabeli zamiast pustych pasów nad i pod treścią
            val gap = (2 * applicationContext.resources.displayMetrics.density).toInt()
            for (row in intArrayOf(R.id.widget_row_names, R.id.widget_row_day, R.id.widget_row_night)) {
                views.setViewPadding(row, 0, gap, 0, gap)
            }
        }

        if (size.passes > 0) {
            views.setInt(R.id.widget_satellite, "setMaxLines", size.passes)
            views.setTextViewText(
                R.id.widget_satellite,
                if (content.passes.isEmpty()) content.passHint
                else content.passes.take(size.passes).joinToString("\n") { passLine(it, System.currentTimeMillis()) }
            )
        }
        if (size.footer) {
            val time = solar?.let { dataTime(it.savedAtMs, System.currentTimeMillis()) } ?: "—"
            views.setTextViewText(
                R.id.widget_updated,
                if (content.offline) AppStrings.get(R.string.wdg_offline, time) else AppStrings.get(R.string.wdg_updated, time)
            )
        }

        // Każda część otwiera swój ekran
        views.setOnClickPendingIntent(android.R.id.background, openScreen(DeepLink.Propagation, 9001))
        views.setOnClickPendingIntent(
            R.id.widget_satellite, openScreen(DeepLink.Satellite(content.passes.firstOrNull()?.satellite.orEmpty()), 9002)
        )
        val refresh = Intent(applicationContext, PropagationWidgetProvider::class.java)
            .setAction(PropagationWidgetProvider.ACTION_REFRESH)
        views.setOnClickPendingIntent(
            R.id.widget_refresh,
            PendingIntent.getBroadcast(applicationContext, 9003, refresh, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        )
        views.setContentDescription(R.id.widget_refresh, AppStrings.get(R.string.wdg_refresh))
        return views
    }

    private fun openScreen(target: DeepLink, requestCode: Int): PendingIntent {
        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            target.writeTo(this)
        }
        return PendingIntent.getActivity(
            applicationContext, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun bindBands(views: RemoteViews, conditions: List<BandCondition>) {
        // Czytnik ekranu dostaje pełne zdania zamiast pojedynczych komórek tabeli
        views.setContentDescription(R.id.widget_bands, formatBands(conditions))
        val bands = conditions.map { it.name }.distinct()
        for (i in NAME_CELLS.indices) {
            val band = bands.getOrNull(i)
            views.setTextViewText(NAME_CELLS[i], band?.let { shortBandName(it) } ?: "")
            for ((cell, time) in listOf(DAY_CELLS[i] to "day", NIGHT_CELLS[i] to "night")) {
                val condition = conditions.firstOrNull { it.name == band && it.time == time }?.condition
                views.setTextViewText(cell, condition?.let { CONDITIONS[it] ?: it } ?: if (band == null) "" else "–")
                setColor(views, cell, conditionColor(condition))
            }
        }
    }

    // Od Androida 12 kolor z zasobów zmienia się razem z trybem ciemnym, bez czekania na odświeżenie
    private fun setColor(views: RemoteViews, id: Int, colorRes: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) views.setColor(id, "setTextColor", colorRes)
        else views.setTextColor(id, applicationContext.getColorCompat(colorRes))
    }

    private fun Context.getColorCompat(id: Int): Int = androidx.core.content.ContextCompat.getColor(this, id)

    companion object {
        const val KEY_FORCE = "force"
        private const val SOLAR_MAX_AGE_MS = 3600_000L

        private val NAME_CELLS = intArrayOf(R.id.widget_name_0, R.id.widget_name_1, R.id.widget_name_2, R.id.widget_name_3)
        private val DAY_CELLS = intArrayOf(R.id.widget_day_0, R.id.widget_day_1, R.id.widget_day_2, R.id.widget_day_3)
        private val NIGHT_CELLS = intArrayOf(R.id.widget_night_0, R.id.widget_night_1, R.id.widget_night_2, R.id.widget_night_3)

        private fun conditionColor(condition: String?): Int = when (condition) {
            "Good" -> R.color.widget_good
            "Fair" -> R.color.widget_fair
            "Poor" -> R.color.widget_poor
            else -> R.color.widget_text
        }

        private fun indices(solar: SolarData) = "SFI ${solar.solarFlux} • A ${solar.aIndex} • K ${solar.kIndex}"

        /** "80m-40m" → "80–40 m". */
        internal fun shortBandName(name: String): String =
            Regex("(\\d+)m-(\\d+)m").matchEntire(name)?.let { "${it.groupValues[1]}–${it.groupValues[2]} m" } ?: name

        /** Godzina danych, a dla starszych niż doba – data, żeby stare dane nie wyglądały na świeże. */
        internal fun dataTime(savedAtMs: Long, nowMs: Long): String =
            SimpleDateFormat(if (nowMs - savedAtMs < 24 * 3600_000L) "HH:mm" else "dd.MM", Locale.getDefault()).format(Date(savedAtMs))

        // Godziny początku i końca zamiast "za X min" – napis nie traci ważności między odświeżeniami
        internal fun passLine(pass: UpcomingPass, nowMs: Long): String {
            val time = SimpleDateFormat("HH:mm", Locale.getDefault())
            // Dzień tygodnia zamiast "jutro" – po północy "jutro" byłoby nieprawdą aż do odświeżenia
            val day = SimpleDateFormat("yyyyMMdd", Locale.US)
            val otherDay = day.format(Date(pass.aosMs)) != day.format(Date(nowMs))
            val prefix = if (otherDay) SimpleDateFormat("EEE", UiLocale).format(Date(pass.aosMs)) + " " else ""
            return "${pass.satellite}  $prefix${time.format(Date(pass.aosMs))}–${time.format(Date(pass.losMs))}  " +
                AppStrings.get(R.string.wdg_max_el, String.format(Locale.US, "%.0f", pass.maxElevation))
        }

        private val CONDITIONS get() = mapOf("Good" to AppStrings.get(R.string.wdg_good), "Fair" to AppStrings.get(R.string.wdg_fair), "Poor" to AppStrings.get(R.string.wdg_poor))

        internal fun formatBands(conditions: List<BandCondition>): String {
            if (conditions.isEmpty()) return AppStrings.get(R.string.wdg_no_bands)
            return conditions.groupBy { it.name }.entries.joinToString("\n") { (band, items) ->
                val day = items.firstOrNull { it.time == "day" }?.condition
                val night = items.firstOrNull { it.time == "night" }?.condition
                AppStrings.get(R.string.wdg_band_line, band, CONDITIONS[day] ?: day ?: "–", CONDITIONS[night] ?: night ?: "–")
            }
        }
    }
}
