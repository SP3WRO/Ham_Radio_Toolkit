package io.github.sp3wro.hamradiotoolkit.background

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.annotation.StringRes
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.github.sp3wro.hamradiotoolkit.AppStrings
import io.github.sp3wro.hamradiotoolkit.R
import io.github.sp3wro.hamradiotoolkit.data.contests.ContestEntry
import io.github.sp3wro.hamradiotoolkit.data.contests.ContestMode
import io.github.sp3wro.hamradiotoolkit.data.contests.ContestSources
import io.github.sp3wro.hamradiotoolkit.data.preferences.ContestReminder
import io.github.sp3wro.hamradiotoolkit.data.preferences.UserPreferencesRepository
import io.github.sp3wro.hamradiotoolkit.data.preferences.dataStore
import io.github.sp3wro.hamradiotoolkit.ui.navigation.DeepLink
import io.github.sp3wro.hamradiotoolkit.ui.screens.rangeText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Rodzaje zawodów, o których można przypominać automatycznie. */
enum class ContestGroup(@StringRes val label: Int) {
    POLISH(R.string.ct_filter_polish),
    VHF(R.string.ct_vhf),
    CW(R.string.ct_mode_cw),
    SSB(R.string.ct_mode_ssb),
    DIGI(R.string.ct_filter_digi);

    fun matches(c: ContestEntry): Boolean = when (this) {
        POLISH -> c.polish
        VHF -> c.vhf
        CW -> ContestMode.CW in c.modes
        SSB -> ContestMode.SSB in c.modes
        DIGI -> ContestMode.DIGI in c.modes || ContestMode.RTTY in c.modes
    }
}

/** Jedno zaplanowane przypomnienie; [groups] puste = zawody zaznaczone dzwonkiem. */
data class PlannedReminder(val contest: ContestReminder, val leadMinutes: Int, val groups: Set<String>) {
    val triggerAtMs: Long get() = contest.startMs - leadMinutes * 60_000L
}

object ContestReminders {
    fun reminderFor(c: ContestEntry) = ContestReminder(c.key, c.name, c.startMs, c.endMs)

    /** Zawody pasujące do wybranych rodzajów – bez cotygodniowych i bez rosyjskich regionalnych. */
    fun automatic(entries: List<ContestEntry>, groups: Set<String>): List<Pair<ContestReminder, Set<String>>> {
        if (groups.isEmpty()) return emptyList()
        val cyclic = ContestSources.cyclicNames(entries)
        return entries.filter { it.name.lowercase() !in cyclic && (it.originalName == null || it.sources.size > 1) }
            .mapNotNull { c ->
                val matching = ContestGroup.values().filter { it.name in groups && it.matches(c) }.map { it.name }.toSet()
                if (matching.isEmpty()) null else reminderFor(c) to matching
            }
    }

    /** Alarmy, które wypadają między [nowMs] a [untilMs]. Zaznaczone dzwonkiem mają pierwszeństwo przed automatycznymi. */
    fun plan(
        manual: List<ContestReminder>, automatic: List<Pair<ContestReminder, Set<String>>>, leads: Set<Int>, nowMs: Long, untilMs: Long
    ): List<PlannedReminder> {
        val all = manual.map { it to emptySet<String>() } + automatic.filter { (c, _) -> manual.none { it.name == c.name && it.startMs == c.startMs } }
        return all.flatMap { (contest, groups) -> leads.map { PlannedReminder(contest, it, groups) } }
            .filter { it.triggerAtMs in (nowMs + 1)..untilMs }
            .sortedBy { it.triggerAtMs }
    }

    internal fun untilText(ms: Long): String {
        val minutes = ((ms + 59_999L) / 60_000L).coerceAtLeast(0).toInt()
        return when {
            minutes < 60 -> AppStrings.get(R.string.dur_minutes, minutes)
            minutes % 60 == 0 || minutes >= 600 -> AppStrings.get(R.string.dur_hours, (minutes + 30) / 60)
            else -> AppStrings.get(R.string.dur_hours_minutes, minutes / 60, minutes % 60)
        }
    }
}

/** Co 12 godzin i po każdej zmianie ustawień: planuje przypomnienia o zawodach na najbliższe półtorej doby. */
class ContestReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val prefs = UserPreferencesRepository(applicationContext.dataStore)
        val manual = prefs.contestReminders.first()
        val groups = prefs.contestAutoGroups.first()
        if (manual.isEmpty() && groups.isEmpty()) return Result.success()
        val automatic = if (groups.isEmpty()) emptyList() else try {
            ContestReminders.automatic(ContestSources.load(applicationContext, background = true).entries, groups)
        } catch (e: Exception) {
            Log.w("ContestReminderWorker", "Kalendarz zawodów niedostępny", e)
            emptyList()
        }
        val now = System.currentTimeMillis()
        ContestReminders.plan(manual, automatic, prefs.contestLeadMinutes.first(), now, now + 36 * 3600_000L)
            .forEach { ContestReminderReceiver.schedule(applicationContext, it) }
        return Result.success()
    }
}

class ContestReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra(EXTRA_KEY) ?: return
        val name = intent.getStringExtra(EXTRA_NAME) ?: return
        val start = intent.getLongExtra(EXTRA_START, 0L)
        val end = intent.getLongExtra(EXTRA_END, 0L)
        val lead = intent.getIntExtra(EXTRA_LEAD, 0)
        val groups = intent.getStringArrayExtra(EXTRA_GROUPS).orEmpty().toSet()
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Od zaplanowania alarmu użytkownik mógł zmienić zdanie
                val prefs = UserPreferencesRepository(context.dataStore)
                val wanted = if (groups.isEmpty()) prefs.contestReminders.first().any { it.key == key }
                else prefs.contestAutoGroups.first().any { it in groups }
                val now = System.currentTimeMillis()
                if (wanted && lead in prefs.contestLeadMinutes.first() && now < end) {
                    val status = if (now < start) AppStrings.get(R.string.ct_starts_in, ContestReminders.untilText(start - now))
                    else AppStrings.get(R.string.ct_running_now)
                    AppNotifications.show(
                        context, AppNotifications.CHANNEL_CONTESTS, 40_000 + Math.floorMod(contestHash(name, start), 10_000),
                        name, status + "\n" + rangeText(start, end, utc = true), target = DeepLink.Contests
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val EXTRA_KEY = "key"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_START = "start"
        private const val EXTRA_END = "end"
        private const val EXTRA_LEAD = "lead"
        private const val EXTRA_GROUPS = "groups"

        private fun contestHash(name: String, startMs: Long) = name.hashCode() * 31 + (startMs / 60_000L).toInt()

        fun schedule(context: Context, reminder: PlannedReminder) {
            val contest = reminder.contest
            val intent = Intent(context, ContestReminderReceiver::class.java).apply {
                putExtra(EXTRA_KEY, contest.key)
                putExtra(EXTRA_NAME, contest.name)
                putExtra(EXTRA_START, contest.startMs)
                putExtra(EXTRA_END, contest.endMs)
                putExtra(EXTRA_LEAD, reminder.leadMinutes)
                putExtra(EXTRA_GROUPS, reminder.groups.toTypedArray())
            }
            val pending = PendingIntent.getBroadcast(
                context, contestHash(contest.name, contest.startMs) * 31 + reminder.leadMinutes, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            setReminderAlarm(context, reminder.triggerAtMs, pending)
        }
    }
}
