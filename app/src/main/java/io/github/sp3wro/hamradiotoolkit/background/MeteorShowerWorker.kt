package io.github.sp3wro.hamradiotoolkit.background

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.github.sp3wro.hamradiotoolkit.AppStrings
import io.github.sp3wro.hamradiotoolkit.R
import io.github.sp3wro.hamradiotoolkit.data.meteors.MeteorShowers
import io.github.sp3wro.hamradiotoolkit.data.meteors.ShowerOccurrence
import io.github.sp3wro.hamradiotoolkit.data.preferences.UserPreferencesRepository
import io.github.sp3wro.hamradiotoolkit.data.preferences.dataStore
import io.github.sp3wro.hamradiotoolkit.ui.navigation.DeepLink
import io.github.sp3wro.hamradiotoolkit.utils.UiLocale
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone

/** Zdarzenie roju, o którym przypominamy: początek aktywności albo maksimum. */
enum class ShowerReminder { START, PEAK }

object MeteorShowerReminders {
    /** Przypomnienie o początku aktywności – do 2 dni wcześniej. */
    const val START_LEAD_MS = 48 * 3600_000L
    /** Przypomnienie o maksimum – do 36 godzin wcześniej (z zapasem na 3-godzinny cykl zadania). */
    const val PEAK_LEAD_MS = 36 * 3600_000L

    /** Przypomnienia, które należą się w chwili [nowMs] dla danej aktywności roju. */
    fun due(occurrence: ShowerOccurrence, nowMs: Long): List<ShowerReminder> = buildList {
        // Początek: od 2 dni przed – dopóki nie nadejdzie pora przypomnienia o maksimum (wtedy tylko ono)
        if (nowMs >= occurrence.startMs - START_LEAD_MS && nowMs < occurrence.peakMs - PEAK_LEAD_MS &&
            nowMs < occurrence.endMs) add(ShowerReminder.START)
        if (nowMs >= occurrence.peakMs - PEAK_LEAD_MS && nowMs < occurrence.peakMs + 6 * 3600_000L) add(ShowerReminder.PEAK)
    }
}

/** Co 3 godziny: przypomnienia o początku aktywności i maksimum obserwowanych rojów meteorów. */
class MeteorShowerWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val prefs = UserPreferencesRepository(applicationContext.dataStore)
        val followed = prefs.followedMeteorShowers.first()
        if (followed.isEmpty()) return Result.success()
        val state = notificationState(applicationContext)
        val now = System.currentTimeMillis()
        val time = SimpleDateFormat("dd.MM HH:mm", UiLocale).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val date = SimpleDateFormat("dd.MM", UiLocale).apply { timeZone = TimeZone.getTimeZone("UTC") }

        for (occurrence in MeteorShowers.upcoming(now, horizonDays = 3)) {
            val shower = occurrence.shower
            if (shower.id !in followed) continue
            val name = AppStrings.get(shower.nameRes)
            for (reminder in MeteorShowerReminders.due(occurrence, now)) {
                val key = "meteor_${occurrence.key}_${reminder.name}"
                if (state.getBoolean(key, false)) continue
                val (title, text) = when (reminder) {
                    ShowerReminder.START -> {
                        val title = if (now < occurrence.startMs) {
                            AppStrings.get(R.string.ntf_meteor_start_in, name, untilText(occurrence.startMs - now))
                        } else {
                            AppStrings.get(R.string.ntf_meteor_started, name)
                        }
                        title to AppStrings.get(
                            R.string.ntf_meteor_start_text, date.format(Date(occurrence.startMs)),
                            time.format(Date(occurrence.peakMs)), date.format(Date(occurrence.endMs - 1))
                        )
                    }
                    ShowerReminder.PEAK -> {
                        val title = if (now < occurrence.peakMs) {
                            AppStrings.get(R.string.ntf_meteor_peak_in, name, untilText(occurrence.peakMs - now))
                        } else {
                            AppStrings.get(R.string.ntf_meteor_peak_now, name)
                        }
                        val zhr = shower.zhr?.toString() ?: AppStrings.get(R.string.met_zhr_variable)
                        title to AppStrings.get(R.string.ntf_meteor_peak_text, time.format(Date(occurrence.peakMs)), zhr)
                    }
                }
                AppNotifications.show(
                    applicationContext, AppNotifications.CHANNEL_METEORS,
                    3200 + MeteorShowers.all.indexOf(shower),
                    title, text,
                    target = DeepLink.MeteorShower(shower.id)
                )
                state.edit().putBoolean(key, true).apply()
            }
        }
        return Result.success()
    }

    private fun untilText(ms: Long): String {
        val hours = ((ms + 3599_999L) / 3600_000L).toInt().coerceAtLeast(1)
        return if (hours >= 36) {
            val days = (hours + 12) / 24
            AppStrings.plural(R.plurals.dur_days, days, days)
        } else {
            AppStrings.get(R.string.dur_hours, hours)
        }
    }
}
