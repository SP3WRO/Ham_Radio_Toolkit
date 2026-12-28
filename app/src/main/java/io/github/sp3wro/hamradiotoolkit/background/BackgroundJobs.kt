package io.github.sp3wro.hamradiotoolkit.background

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import io.github.sp3wro.hamradiotoolkit.data.preferences.UserPreferencesRepository
import io.github.sp3wro.hamradiotoolkit.widget.WidgetUpdateWorker
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/** Włącza/wyłącza zadania w tle zgodnie z ustawieniami – wyłączone nie zużywają baterii ani transferu. */
object BackgroundJobs {
    private const val SPACE_WEATHER = "space_weather"
    private const val DX_ALERTS = "dx_alerts"
    private const val SAT_PASSES = "satellite_passes"
    private const val SAT_PASSES_NOW = "satellite_passes_now"
    private const val CONTESTS = "contest_reminders"
    private const val METEOR_SHOWERS = "meteor_showers"
    const val WIDGET = "widget_update"

    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    suspend fun sync(context: Context, prefs: UserPreferencesRepository) {
        val wm = WorkManager.getInstance(context)
        AppNotifications.createChannels(context)

        if (prefs.notifySpaceWeather.first()) {
            wm.enqueueUniquePeriodicWork(
                SPACE_WEATHER, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SpaceWeatherWorker>(1, TimeUnit.HOURS).setConstraints(online).build()
            )
        } else {
            wm.cancelUniqueWork(SPACE_WEATHER)
        }

        if (prefs.dxAlerts.first().enabled) {
            wm.enqueueUniquePeriodicWork(
                DX_ALERTS, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<DxAlertWorker>(15, TimeUnit.MINUTES).setConstraints(online).build()
            )
        } else {
            wm.cancelUniqueWork(DX_ALERTS)
        }

        if (prefs.watchedSatellites.first().isNotEmpty()) {
            wm.enqueueUniquePeriodicWork(
                SAT_PASSES, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SatellitePassWorker>(3, TimeUnit.HOURS).build()
            )
        } else {
            wm.cancelUniqueWork(SAT_PASSES)
        }

        if (prefs.contestReminders.first().isNotEmpty() || prefs.contestAutoGroups.first().isNotEmpty()) {
            wm.enqueueUniquePeriodicWork(
                CONTESTS, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<ContestReminderWorker>(12, TimeUnit.HOURS).build()
            )
        } else {
            wm.cancelUniqueWork(CONTESTS)
        }

        // Roje meteorów liczone lokalnie (bez sieci) – co 3 godziny wystarczy z zapasem
        if (prefs.followedMeteorShowers.first().isNotEmpty()) {
            wm.enqueueUniquePeriodicWork(
                METEOR_SHOWERS, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<MeteorShowerWorker>(3, TimeUnit.HOURS).build()
            )
        } else {
            wm.cancelUniqueWork(METEOR_SHOWERS)
        }
    }

    /** Natychmiastowe przeliczenie przypomnień – po zmianie listy obserwowanych satelitów. */
    fun refreshSatelliteReminders(context: Context) {
        refreshWidget(context)
        WorkManager.getInstance(context).enqueueUniqueWork(
            SAT_PASSES_NOW, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<SatellitePassWorker>().build()
        )
    }

    /** Natychmiastowe zaplanowanie przypomnień o zawodach – po zaznaczeniu dzwonka albo zmianie ustawień. */
    fun refreshContestReminders(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "${CONTESTS}_now", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<ContestReminderWorker>().build()
        )
    }

    /** "Sprawdź teraz": jednorazowe sprawdzenie spotów z obecnymi ustawieniami alertów. */
    fun checkDxAlertsNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "${DX_ALERTS}_now", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<DxAlertWorker>().setInputData(workDataOf(DxAlertWorker.KEY_MANUAL to true)).build()
        )
    }

    /** Natychmiastowe sprawdzenie przypomnień o rojach – po włączeniu powiadomień dla roju. */
    fun refreshMeteorReminders(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "${METEOR_SHOWERS}_now", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<MeteorShowerWorker>().build()
        )
    }

    // Bez wymogu sieci: przeloty satelitów liczą się lokalnie, a dane słoneczne są wtedy z ostatniej kopii.
    // UPDATE zmienia też zadanie zaplanowane przez starszą wersję aplikacji
    fun scheduleWidget(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WIDGET, ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<WidgetUpdateWorker>(30, TimeUnit.MINUTES).build()
        )
    }

    /** Natychmiastowe przerysowanie widżetu; [force] – pobierz też nowe dane (przycisk odświeżania). */
    fun refreshWidget(context: Context, force: Boolean = false) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "widget_update_now", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<WidgetUpdateWorker>()
                .setInputData(workDataOf(WidgetUpdateWorker.KEY_FORCE to force)).build()
        )
    }

    fun cancelWidget(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WIDGET)
    }
}
