package io.github.sp3wro.hamradiotoolkit.background

import io.github.sp3wro.hamradiotoolkit.R
import io.github.sp3wro.hamradiotoolkit.AppStrings
import io.github.sp3wro.hamradiotoolkit.ui.navigation.DeepLink
import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.github.sp3wro.hamradiotoolkit.data.dxcc.CtyRepository
import io.github.sp3wro.hamradiotoolkit.data.network.DxClusterApi
import io.github.sp3wro.hamradiotoolkit.data.network.HttpClients
import io.github.sp3wro.hamradiotoolkit.data.preferences.UserPreferencesRepository
import io.github.sp3wro.hamradiotoolkit.data.preferences.dataStore
import io.github.sp3wro.hamradiotoolkit.data.repository.LogbookRepository
import io.github.sp3wro.hamradiotoolkit.data.model.bandForKhz
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.IOException

// Stan powiadomień (co już zgłoszono), żeby nie powtarzać tych samych alertów
internal fun notificationState(context: Context) =
    context.getSharedPreferences("notification_state", Context.MODE_PRIVATE)

private suspend fun httpGet(url: String): String = withContext(Dispatchers.IO) {
    HttpClients.default.newCall(Request.Builder().url(url).build()).execute().use { response ->
        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
        response.body?.string() ?: throw IOException(AppStrings.get(R.string.err_empty_response))
    }
}

/** Co godzinę: Kp powyżej progu i ostrzeżenia geomagnetyczne NOAA. */
class SpaceWeatherWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val prefs = UserPreferencesRepository(applicationContext.dataStore)
        if (!prefs.notifySpaceWeather.first()) return Result.success()
        // W ciszy nocnej nic nie zgłaszamy; ostrzeżenia z ostatnich 12 h przyjdą po jej zakończeniu
        if (prefs.quietHours.first()?.isNow() == true) return Result.success()
        val threshold = prefs.kpThreshold.first()
        val state = notificationState(applicationContext)
        return try {
            SpaceWeather.latestKp(httpGet(SpaceWeather.KP_URL))?.let { reading ->
                if (reading.kp >= threshold && state.getString("last_kp_time", null) != reading.timeTag) {
                    AppNotifications.show(
                        applicationContext, AppNotifications.CHANNEL_SPACE_WEATHER, 3001,
                        AppStrings.get(R.string.ntf_storm), SpaceWeather.describe(reading.kp),
                        target = DeepLink.Propagation
                    )
                    state.edit().putString("last_kp_time", reading.timeTag).apply()
                }
            }
            // Ostrzeżenia z ostatnich 12 h, każde zgłaszane raz
            val lastSeenMs = state.getLong("last_alert_ms", 0L)
            val since = maxOf(lastSeenMs + 1, System.currentTimeMillis() - 12 * 3600_000L)
            val alerts = SpaceWeather.geomagneticAlerts(httpGet(SpaceWeather.ALERTS_URL), since)
            alerts.lastOrNull()?.let { newest ->
                AppNotifications.show(
                    applicationContext, AppNotifications.CHANNEL_SPACE_WEATHER, 3002,
                    AppStrings.get(R.string.ntf_noaa), AppStrings.get(R.string.ntf_issued, newest.headline, newest.issued.take(16)),
                    target = DeepLink.Propagation
                )
                state.edit().putLong("last_alert_ms", newest.issuedMs).apply()
            }
            Result.success()
        } catch (e: Exception) {
            Log.w(TAG, "Pogoda kosmiczna niedostępna", e)
            Result.retry()
        }
    }

    private companion object {
        const val TAG = "SpaceWeatherWorker"
    }
}

/** Co 15 minut: spoty DX Summit pasujące do ustawień alertów (nowy kraj, pasmo, emisja, obserwowane znaki). */
class DxAlertWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private class Hit(val reason: DxAlertReason, val dxcc: Int?, val text: String)

    override suspend fun doWork(): Result {
        val prefs = UserPreferencesRepository(applicationContext.dataStore)
        val settings = prefs.dxAlerts.first()
        // "Sprawdź teraz" w ustawieniach: pomija ciszę nocną i pamięć zgłoszonych, zawsze kończy się powiadomieniem
        val manual = inputData.getBoolean(KEY_MANUAL, false)
        if (!settings.enabled) return Result.success()
        if (!manual && prefs.quietHours.first()?.isNow() == true) return Result.success()
        val cty = CtyRepository.get(applicationContext) ?: return if (manual) unavailable() else Result.retry()
        val logbook = LogbookRepository.get(applicationContext)
        val worked = withContext(Dispatchers.IO) { logbook.workedSlots() }
        val myContinent = if (settings.nearSpottersOnly) cty.resolve(prefs.userCallsign.first())?.continent else null

        return try {
            // Przy dużym ruchu (zawody) 100 spotów to mniej niż 15 minut między sprawdzeniami
            val spots = DxClusterApi.create().getSpots(limit = 300)
            val state = notificationState(applicationContext)
            val now = System.currentTimeMillis()
            val editor = state.edit()
            // Pamięć zgłoszonych alertów nie rośnie bez końca
            state.all.filter { (k, v) -> k.startsWith("dx_") && v is Long && now - v > 48 * 3600_000L }.keys.forEach { editor.remove(it) }
            val hits = mutableListOf<Hit>()
            val seen = HashSet<String>()
            for (spot in spots) {
                val entity = cty.resolve(spot.dxCall)
                val khz = if (spot.frequency < 1000.0) spot.frequency * 1000.0 else spot.frequency
                val band = bandForKhz(khz) ?: continue
                val mode = DxAlertRules.modeGroup(khz, spot.info)
                val reason = DxAlertRules.reason(spot.dxCall, entity?.dxcc, band, mode, worked, settings) ?: continue
                // Spot z innego kontynentu niewiele mówi o tym, czy stację słychać u nas
                if (myContinent != null && cty.resolve(spot.deCall.substringBefore('-'))?.continent != myContinent) continue
                val key = DxAlertRules.key(reason, spot.dxCall, entity?.dxcc, band, mode)
                if (!seen.add(key)) continue
                if (!manual && now - state.getLong(key, 0L) < settings.repeatHours * 3600_000L) continue
                editor.putLong(key, now)
                val what = AppStrings.get(
                    when (reason) {
                        DxAlertReason.WATCHED_CALL -> R.string.dxa_reason_call
                        DxAlertReason.NEW_COUNTRY -> R.string.dxa_reason_country
                        DxAlertReason.NEW_BAND -> R.string.dxa_reason_band
                        DxAlertReason.NEW_MODE -> R.string.dxa_reason_mode
                    }
                )
                val modeLabel = if (mode == "PHONE") AppStrings.get(R.string.stats_phone) else mode
                hits += Hit(
                    reason,
                    entity?.dxcc,
                    "${spot.dxCall} ${String.format(java.util.Locale.US, "%.1f", khz)} kHz ($band, $modeLabel) – $what" +
                        entity?.let { ": ${it.name}" }.orEmpty()
                )
            }
            editor.apply()
            if (hits.isNotEmpty()) {
                val sorted = hits.sortedBy { it.reason }
                // Ten sam kraj na kilku pasmach to kilka wierszy, ale jeden nowy kraj
                val countries = hits.distinctBy { it.dxcc }.size
                AppNotifications.show(
                    applicationContext, AppNotifications.CHANNEL_DX, 3101,
                    when {
                        hits.any { it.reason != DxAlertReason.NEW_COUNTRY } -> AppStrings.get(R.string.dxa_title, hits.size)
                        countries == 1 -> AppStrings.get(R.string.ntf_new_country)
                        else -> AppStrings.get(R.string.ntf_new_countries, countries)
                    },
                    sorted.take(MAX_LINES).joinToString("\n") { it.text } + if (hits.size > MAX_LINES) "\n…" else "",
                    target = DeepLink.DxCluster
                )
            } else if (manual) {
                notify(AppStrings.get(R.string.dxa_none, spots.size))
            }
            Result.success()
        } catch (e: Exception) {
            Log.w("DxAlertWorker", "DX Summit niedostępny", e)
            if (manual) unavailable() else Result.retry()
        }
    }

    private fun unavailable(): Result {
        notify(AppStrings.get(R.string.dxa_unavailable))
        return Result.success()
    }

    private fun notify(text: String) = AppNotifications.show(
        applicationContext, AppNotifications.CHANNEL_DX, 3101, AppStrings.get(R.string.dxa_section), text, target = DeepLink.DxCluster
    )

    companion object {
        const val KEY_MANUAL = "manual"
        private const val MAX_LINES = 8
    }
}
