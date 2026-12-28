package io.github.sp3wro.hamradiotoolkit.ui.screens

import android.Manifest
import android.app.AlarmManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.sp3wro.hamradiotoolkit.background.ContestGroup
import io.github.sp3wro.hamradiotoolkit.background.DxAlertRules
import io.github.sp3wro.hamradiotoolkit.background.QuietHours
import io.github.sp3wro.hamradiotoolkit.data.preferences.DxAlertSettings
import io.github.sp3wro.hamradiotoolkit.ui.components.SettingsMultiChoiceItem
import java.util.Locale
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import io.github.sp3wro.hamradiotoolkit.background.AppNotifications
import io.github.sp3wro.hamradiotoolkit.background.BackgroundJobs
import io.github.sp3wro.hamradiotoolkit.data.preferences.CredentialsRepository
import io.github.sp3wro.hamradiotoolkit.data.preferences.ServiceCredentials
import io.github.sp3wro.hamradiotoolkit.data.preferences.UserPreferencesRepository
import io.github.sp3wro.hamradiotoolkit.ui.components.SettingsChoiceItem
import io.github.sp3wro.hamradiotoolkit.ui.components.SettingsDivider
import io.github.sp3wro.hamradiotoolkit.ui.components.SettingsItem
import io.github.sp3wro.hamradiotoolkit.ui.components.SettingsSection
import io.github.sp3wro.hamradiotoolkit.ui.components.SettingsSwitchItem
import io.github.sp3wro.hamradiotoolkit.ui.components.SettingsTextItem
import io.github.sp3wro.hamradiotoolkit.widget.PropagationWidgetProvider
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import io.github.sp3wro.hamradiotoolkit.R

private val ALERT_BANDS = listOf("160m", "80m", "60m", "40m", "30m", "20m", "17m", "15m", "12m", "10m", "6m", "4m", "2m", "70cm", "3cm")
private val CONTEST_LEADS = listOf(15, 30, 60, 180, 1440)

/** Osobny ekran: wszystkie alerty i przypomnienia z ich szczegółami. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationSettingsScreen(repository: UserPreferencesRepository, onOpenContests: () -> Unit, onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_notifications_open)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                }
            )
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            NotificationsSettings(repository, onOpenContests)
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
fun NotificationsSettings(repository: UserPreferencesRepository, onOpenContests: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val spaceWeather by repository.notifySpaceWeather.collectAsState(initial = false)
    val dx by repository.dxAlerts.collectAsState(initial = DxAlertSettings())
    val quiet by repository.quietHours.collectAsState(initial = null)
    val contestReminders by repository.contestReminders.collectAsState(initial = emptyList())
    val contestLeads by repository.contestLeadMinutes.collectAsState(initial = setOf(60))
    val contestGroups by repository.contestAutoGroups.collectAsState(initial = emptySet())
    val kpThreshold by repository.kpThreshold.collectAsState(initial = 5)
    val reminderMinutes by repository.satReminderMinutes.collectAsState(initial = 5)
    val minElevation by repository.satReminderMinElevation.collectAsState(initial = 10)
    val watched by repository.watchedSatellites.collectAsState(initial = emptySet())

    // Android 8+: widżet można dodać prosto z ustawień, o ile pozwala na to launcher
    val widgetManager = remember { AppWidgetManager.getInstance(context) }
    val canPinWidget = remember { Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && widgetManager.isRequestPinAppWidgetSupported }

    // Akcja czekająca na zgodę na powiadomienia (Android 13+)
    var pendingAction by remember { mutableStateOf<(suspend () -> Unit)?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = pendingAction
        pendingAction = null
        if (granted && action != null) scope.launch { action() }
    }

    fun update(enable: Boolean, action: suspend () -> Unit) {
        val wrapped: suspend () -> Unit = {
            action()
            BackgroundJobs.sync(context.applicationContext, repository)
        }
        if (enable && !AppNotifications.canNotify(context)) {
            pendingAction = wrapped
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            scope.launch { wrapped() }
        }
    }

    fun refreshReminders(action: suspend () -> Unit) {
        scope.launch {
            action()
            BackgroundJobs.refreshSatelliteReminders(context.applicationContext)
        }
    }

    fun updateDx(enable: Boolean = false, change: (DxAlertSettings) -> DxAlertSettings) = update(enable) { repository.updateDxAlerts(change) }

    fun updateContests(enable: Boolean, action: suspend () -> Unit) = update(enable) {
        action()
        BackgroundJobs.refreshContestReminders(context.applicationContext)
    }

    SettingsSection(stringResource(R.string.dxa_section), Icons.Filled.Public) {
        SettingsSwitchItem(
            title = stringResource(R.string.dxa_new_country),
            summary = stringResource(R.string.settings_new_countries_desc),
            checked = dx.newCountry
        ) { on -> updateDx(on) { it.copy(newCountry = on) } }
        SettingsDivider()
        SettingsSwitchItem(
            title = stringResource(R.string.dxa_new_band),
            summary = stringResource(R.string.dxa_new_band_desc),
            checked = dx.newBand
        ) { on -> updateDx(on) { it.copy(newBand = on) } }
        SettingsDivider()
        SettingsSwitchItem(
            title = stringResource(R.string.dxa_new_mode),
            summary = stringResource(R.string.dxa_new_mode_desc),
            checked = dx.newMode
        ) { on -> updateDx(on) { it.copy(newMode = on) } }
        SettingsDivider()
        val callsInvalid = stringResource(R.string.dxa_calls_invalid)
        SettingsTextItem(
            title = stringResource(R.string.dxa_calls),
            value = dx.calls.sorted().joinToString(", "),
            emptySummary = stringResource(R.string.dxa_calls_desc),
            placeholder = "3Y0K, HF0*",
            uppercase = true,
            validate = { if (DxAlertRules.areValidCalls(it)) null else callsInvalid }
        ) { text ->
            val calls = DxAlertRules.parseCalls(text)
            updateDx(calls.isNotEmpty()) { it.copy(calls = calls) }
        }
        if (dx.enabled) {
            SettingsDivider()
            SettingsMultiChoiceItem(
                title = stringResource(R.string.dxa_bands),
                options = ALERT_BANDS.map { it to it },
                selected = dx.bands,
                emptySummary = stringResource(R.string.common_all)
            ) { bands -> updateDx { it.copy(bands = bands) } }
            SettingsDivider()
            SettingsMultiChoiceItem(
                title = stringResource(R.string.dxa_modes),
                options = listOf("CW" to "CW", "PHONE" to stringResource(R.string.stats_phone), "DIGI" to stringResource(R.string.ct_filter_digi)),
                selected = dx.modes,
                emptySummary = stringResource(R.string.common_all)
            ) { modes -> updateDx { it.copy(modes = modes) } }
            SettingsDivider()
            SettingsSwitchItem(
                title = stringResource(R.string.dxa_near),
                summary = stringResource(R.string.dxa_near_desc),
                checked = dx.nearSpottersOnly
            ) { on -> updateDx { it.copy(nearSpottersOnly = on) } }
            SettingsDivider()
            SettingsChoiceItem(
                title = stringResource(R.string.dxa_repeat),
                options = listOf(1, 3, 6, 12, 24).map { it to stringResource(R.string.dur_hours, it) },
                selected = dx.repeatHours
            ) { hours -> updateDx { it.copy(repeatHours = hours) } }
            SettingsDivider()
            val checking = stringResource(R.string.dxa_checking)
            SettingsItem(
                title = stringResource(R.string.dxa_check_now),
                summary = stringResource(R.string.dxa_check_now_desc),
                onClick = {
                    update(true) { BackgroundJobs.checkDxAlertsNow(context.applicationContext) }
                    Toast.makeText(context, checking, Toast.LENGTH_SHORT).show()
                }
            )
        }
    }

    SettingsSection(stringResource(R.string.ctr_section), Icons.Filled.EmojiEvents) {
        val upcoming = contestReminders.filter { it.endMs > System.currentTimeMillis() }.sortedBy { it.startMs }
        SettingsItem(
            title = stringResource(R.string.ctr_marked),
            summary = if (upcoming.isEmpty()) stringResource(R.string.ctr_marked_empty) else upcoming.joinToString(", ") { it.name },
            onClick = onOpenContests
        )
        SettingsDivider()
        SettingsMultiChoiceItem(
            title = stringResource(R.string.ctr_auto),
            options = ContestGroup.values().map { it.name to stringResource(it.label) },
            selected = contestGroups,
            emptySummary = stringResource(R.string.ctr_auto_empty)
        ) { groups -> updateContests(groups.isNotEmpty()) { repository.saveContestAutoGroups(groups) } }
        SettingsDivider()
        SettingsMultiChoiceItem(
            title = stringResource(R.string.ctr_when),
            options = CONTEST_LEADS.map { minutes ->
                minutes to if (minutes < 60) stringResource(R.string.dur_minutes, minutes) else stringResource(R.string.dur_hours, minutes / 60)
            },
            selected = contestLeads,
            emptySummary = "",
            allowEmpty = false
        ) { leads -> updateContests(false) { repository.saveContestLeadMinutes(leads) } }
    }

    SettingsSection(stringResource(R.string.quiet_title), Icons.Filled.Bedtime) {
        SettingsSwitchItem(
            title = stringResource(R.string.quiet_mute),
            summary = stringResource(R.string.quiet_desc),
            checked = quiet != null
        ) { on -> scope.launch { repository.saveQuietHours(if (on) QuietHours(22, 7) else null) } }
        quiet?.let { hours ->
            val options = (0..23).map { it to String.format(Locale.US, "%02d:00", it) }
            SettingsDivider()
            SettingsChoiceItem(title = stringResource(R.string.quiet_from), options = options, selected = hours.fromHour) {
                scope.launch { repository.saveQuietHours(hours.copy(fromHour = it)) }
            }
            SettingsDivider()
            SettingsChoiceItem(title = stringResource(R.string.quiet_to), options = options, selected = hours.toHour) {
                scope.launch { repository.saveQuietHours(hours.copy(toHour = it)) }
            }
        }
    }

    SettingsSection(stringResource(R.string.settings_section_other_alerts), Icons.Filled.Notifications) {
        SettingsSwitchItem(
            title = stringResource(R.string.settings_storms),
            summary = stringResource(R.string.settings_storms_desc),
            checked = spaceWeather
        ) { enable -> update(enable) { repository.saveNotifySpaceWeather(enable) } }
        if (spaceWeather) {
            SettingsDivider()
            SettingsChoiceItem(
                title = stringResource(R.string.settings_kp_threshold),
                options = listOf(4 to stringResource(R.string.settings_kp_4), 5 to stringResource(R.string.settings_kp_5), 6 to "Kp 6 (G2)", 7 to "Kp 7 (G3)", 8 to "Kp 8 (G4)"),
                selected = kpThreshold
            ) { scope.launch { repository.saveKpThreshold(it) } }
        }
        SettingsDivider()
        SettingsItem(
            title = stringResource(R.string.settings_watched_sats),
            summary = if (watched.isEmpty()) stringResource(R.string.settings_watched_sats_empty)
            else watched.sorted().joinToString(", ")
        )
        SettingsDivider()
        SettingsChoiceItem(
            title = stringResource(R.string.settings_pass_reminder),
            options = listOf(2, 5, 10, 15).map { it to stringResource(R.string.settings_minutes_before_aos, it) },
            selected = reminderMinutes
        ) { refreshReminders { repository.saveSatReminder(it, minElevation) } }
        SettingsDivider()
        SettingsChoiceItem(
            title = stringResource(R.string.settings_min_elevation),
            options = listOf(0, 10, 20, 30).map { it to stringResource(R.string.settings_elevation_value, it) },
            selected = minElevation
        ) { refreshReminders { repository.saveSatReminder(reminderMinutes, it) } }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        ) {
            SettingsDivider()
            SettingsItem(
                title = stringResource(R.string.settings_exact_alarms),
                summary = stringResource(R.string.settings_exact_alarms_desc),
                onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:${context.packageName}".toUri())
                    )
                }
            )
        }
        SettingsDivider()
        SettingsItem(
            title = stringResource(R.string.settings_widget),
            summary = stringResource(if (canPinWidget) R.string.settings_widget_tap else R.string.settings_widget_desc),
            onClick = if (canPinWidget) {
                {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        widgetManager.requestPinAppWidget(
                            ComponentName(context, PropagationWidgetProvider::class.java), null, null
                        )
                    }
                }
            } else null
        )
    }
}

@Composable
fun AccountsSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember { CredentialsRepository(context) }
    val credentials by repository.credentials.collectAsState(initial = ServiceCredentials())

    fun update(change: (ServiceCredentials) -> ServiceCredentials) {
        scope.launch { repository.save(change(repository.current())) }
    }

    SettingsSection(stringResource(R.string.settings_section_accounts), Icons.Filled.Key) {
        SettingsItem(
            title = stringResource(R.string.settings_security),
            summary = stringResource(R.string.settings_security_desc)
        )
        SettingsDivider()
        SettingsTextItem(title = stringResource(R.string.settings_login, "HamQTH"), value = credentials.hamQthUser,
            emptySummary = stringResource(R.string.settings_hamqth_desc)) { v -> update { it.copy(hamQthUser = v) } }
        SettingsDivider()
        SettingsTextItem(title = stringResource(R.string.settings_password, "HamQTH"), value = credentials.hamQthPassword, isSecret = true) { v ->
            update { it.copy(hamQthPassword = v) }
        }
        SettingsDivider()
        SettingsTextItem(title = stringResource(R.string.settings_login, "QRZCQ"), value = credentials.qrzcqUser,
            emptySummary = stringResource(R.string.settings_qrzcq_desc)) { v -> update { it.copy(qrzcqUser = v) } }
        SettingsDivider()
        SettingsTextItem(title = stringResource(R.string.settings_password, "QRZCQ"), value = credentials.qrzcqPassword, isSecret = true) { v ->
            update { it.copy(qrzcqPassword = v) }
        }
        SettingsDivider()
        SettingsTextItem(title = stringResource(R.string.settings_qrz_key), value = credentials.qrzLogbookKey, isSecret = true,
            emptySummary = stringResource(R.string.settings_qrz_key_desc)) { v -> update { it.copy(qrzLogbookKey = v) } }
        SettingsDivider()
        SettingsTextItem(title = stringResource(R.string.settings_login, "eQSL"), value = credentials.eqslUser, uppercase = true) { v ->
            update { it.copy(eqslUser = v) }
        }
        SettingsDivider()
        SettingsTextItem(title = stringResource(R.string.settings_password, "eQSL"), value = credentials.eqslPassword, isSecret = true) { v ->
            update { it.copy(eqslPassword = v) }
        }
        SettingsDivider()
        SettingsTextItem(title = stringResource(R.string.settings_login, "LoTW"), value = credentials.lotwUser,
            emptySummary = stringResource(R.string.settings_lotw_desc)) { v -> update { it.copy(lotwUser = v) } }
        SettingsDivider()
        SettingsTextItem(title = stringResource(R.string.settings_password, "LoTW"), value = credentials.lotwPassword, isSecret = true) { v ->
            update { it.copy(lotwPassword = v) }
        }
    }
}
