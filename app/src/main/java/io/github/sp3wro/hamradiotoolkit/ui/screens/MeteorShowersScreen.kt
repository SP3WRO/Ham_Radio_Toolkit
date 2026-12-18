package io.github.sp3wro.hamradiotoolkit.ui.screens

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.sp3wro.hamradiotoolkit.R
import io.github.sp3wro.hamradiotoolkit.background.AppNotifications
import io.github.sp3wro.hamradiotoolkit.background.BackgroundJobs
import io.github.sp3wro.hamradiotoolkit.data.meteors.MeteorShowers
import io.github.sp3wro.hamradiotoolkit.data.meteors.ShowerOccurrence
import io.github.sp3wro.hamradiotoolkit.data.preferences.UserPreferencesRepository
import io.github.sp3wro.hamradiotoolkit.data.preferences.dataStore
import io.github.sp3wro.hamradiotoolkit.utils.UiLocale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone

private enum class MeteorFilter(@StringRes val label: Int) {
    ALL(R.string.common_all),
    ACTIVE(R.string.met_filter_active),
    FOLLOWED(R.string.met_filter_followed)
}

private const val HOUR_MS = 3600_000L
private const val DAY_MS = 24 * HOUR_MS

/** Kalendarz rojów meteorów (IMO) dla łączności meteor scatter, z powiadomieniami o wybranych rojach. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MeteorShowersScreen(
    highlightId: String = "",
    onSettingsClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    val prefs = remember { UserPreferencesRepository(context.applicationContext.dataStore) }
    val followed by prefs.followedMeteorShowers.collectAsState(initial = emptySet())

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            now = System.currentTimeMillis()
        }
    }
    // Lista przeliczana co godzinę (a nie co minutę) – zmienia się tylko o północy i na końcu aktywności
    val occurrences = remember(now / HOUR_MS) { MeteorShowers.upcoming(now) }
    var filter by rememberSaveable { mutableStateOf(MeteorFilter.ALL) }

    fun setFollowed(id: String, follow: Boolean) {
        scope.launch {
            prefs.setMeteorShowerFollowed(id, follow)
            BackgroundJobs.sync(context.applicationContext, prefs)
            if (follow) {
                BackgroundJobs.refreshMeteorReminders(context.applicationContext)
                val name = MeteorShowers.byId(id)?.let { res.getString(it.nameRes) } ?: id
                Toast.makeText(context, res.getString(R.string.met_notify_enabled, name), Toast.LENGTH_LONG).show()
            }
        }
    }
    var pendingFollow by rememberSaveable { mutableStateOf<String?>(null) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val id = pendingFollow
        pendingFollow = null
        if (granted && id != null) setFollowed(id, true)
    }
    val toggleFollow: (String) -> Unit = { id ->
        val follow = id !in followed
        if (follow && !AppNotifications.canNotify(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pendingFollow = id
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            setFollowed(id, follow)
        }
    }

    val visible = occurrences.filter {
        when (filter) {
            MeteorFilter.ALL -> true
            MeteorFilter.ACTIVE -> it.isActive(now)
            MeteorFilter.FOLLOWED -> it.shower.id in followed
        }
    }
    val active = visible.filter { it.isActive(now) }.sortedBy { it.peakMs }
    val upcoming = visible.filter { it.startMs > now }

    // Wejście z powiadomienia: przewinięcie do roju z powiadomienia
    val listState = rememberLazyListState()
    var highlightShown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(highlightId, occurrences) {
        if (highlightShown || highlightId.isBlank()) return@LaunchedEffect
        highlightShown = true
        filter = MeteorFilter.ALL
        // Kolejność pozycji jak w LazyColumn poniżej: filtry, [nagłówek, aktywne], [nagłówek, nadchodzące]
        val all = occurrences
        val activeAll = all.filter { it.isActive(now) }.sortedBy { it.peakMs }
        val upcomingAll = all.filter { it.startMs > now }
        val activeIndex = activeAll.indexOfFirst { it.shower.id == highlightId }
        val upcomingIndex = upcomingAll.indexOfFirst { it.shower.id == highlightId }
        val index = when {
            activeIndex >= 0 -> 2 + activeIndex
            upcomingIndex >= 0 -> 1 + (if (activeAll.isNotEmpty()) 1 + activeAll.size else 0) + 1 + upcomingIndex
            else -> return@LaunchedEffect
        }
        listState.animateScrollToItem(index)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tool_meteors)) },
                actions = {
                    IconButton(onClick = onSettingsClick) {
                        Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.common_settings))
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "filters") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.met_intro), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MeteorFilter.values().forEach { f ->
                            FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(stringResource(f.label)) })
                        }
                    }
                }
            }
            if (active.isNotEmpty()) {
                item(key = "active_header") { MeteorSectionHeader(stringResource(R.string.met_active_header, active.size)) }
                active.forEach { o ->
                    item(key = "a_${o.key}") {
                        ShowerCard(o, now, o.shower.id in followed, o.shower.id == highlightId) { toggleFollow(o.shower.id) }
                    }
                }
            }
            if (upcoming.isNotEmpty()) {
                item(key = "upcoming_header") { MeteorSectionHeader(stringResource(R.string.met_upcoming_header, upcoming.size)) }
                upcoming.forEach { o ->
                    item(key = "u_${o.key}") {
                        ShowerCard(o, now, o.shower.id in followed, o.shower.id == highlightId) { toggleFollow(o.shower.id) }
                    }
                }
            }
            if (visible.isEmpty()) {
                item(key = "empty") {
                    Text(stringResource(R.string.met_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item(key = "footer") {
                Text(
                    stringResource(R.string.met_footer),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun MeteorSectionHeader(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp, start = 4.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShowerCard(
    occurrence: ShowerOccurrence,
    now: Long,
    followed: Boolean,
    highlighted: Boolean,
    onToggleFollow: () -> Unit
) {
    val shower = occurrence.shower
    val activeNow = occurrence.isActive(now)
    val nearPeak = kotlin.math.abs(occurrence.peakMs - now) < 12 * HOUR_MS
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = if (activeNow) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        else CardDefaults.cardColors(),
        border = if (highlighted) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
    ) {
        Column(modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(shower.nameRes), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        MeteorChip(
                            stringResource(R.string.met_zhr, shower.zhr?.toString() ?: stringResource(R.string.met_zhr_variable)),
                            if (shower.isMajor) Color(0xFF2E7D32) else Color(0xFF607D8B)
                        )
                        MeteorChip(stringResource(R.string.met_velocity, shower.velocityKmS), Color(0xFF455A64))
                        if (shower.daytime) MeteorChip(stringResource(R.string.met_daytime), Color(0xFFEF6C00))
                    }
                }
                IconButton(onClick = onToggleFollow) {
                    Icon(
                        if (followed) Icons.Filled.Notifications else Icons.Filled.NotificationsNone,
                        contentDescription = if (followed) stringResource(R.string.met_notify_off) else stringResource(R.string.met_notify_on),
                        tint = if (followed) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Text(
                statusText(occurrence, now, nearPeak),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = when {
                    nearPeak -> MaterialTheme.colorScheme.error
                    activeNow -> MaterialTheme.colorScheme.onPrimaryContainer
                    else -> MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.padding(end = 10.dp)
            )

            // Trzy etapy: początek – maksimum – koniec, z czasem względnym
            val dateFmt = SimpleDateFormat("dd.MM", UiLocale).apply { timeZone = TimeZone.getTimeZone("UTC") }
            val peakFmt = SimpleDateFormat("dd.MM HH:mm", UiLocale).apply { timeZone = TimeZone.getTimeZone("UTC") }
            Row(modifier = Modifier.fillMaxWidth().padding(end = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ShowerStage(stringResource(R.string.met_start), dateFmt.format(Date(occurrence.startMs)), occurrence.startMs, now, Modifier.weight(1f))
                ShowerStage(stringResource(R.string.met_peak), peakFmt.format(Date(occurrence.peakMs)) + " UTC", occurrence.peakMs, now, Modifier.weight(1.3f), emphasized = true)
                ShowerStage(stringResource(R.string.met_end), dateFmt.format(Date(occurrence.endMs - 1)), occurrence.endMs, now, Modifier.weight(1f))
            }
            if (activeNow) ActivityBar(occurrence, now, Modifier.padding(end = 10.dp))

            Text(
                listOfNotNull(
                    stringResource(R.string.met_radiant, shower.radiantRa, (if (shower.radiantDec >= 0) "+" else "") + shower.radiantDec),
                    shower.parentBody?.let { stringResource(R.string.met_parent, it) }
                ).joinToString(" • "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (shower.daytime) {
                Text(stringResource(R.string.met_daytime_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 10.dp))
            }
        }
    }
}

@Composable
private fun MeteorChip(text: String, color: Color) {
    Box(modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(color).padding(horizontal = 7.dp, vertical = 2.dp)) {
        Text(text, color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ShowerStage(label: String, date: String, timeMs: Long, now: Long, modifier: Modifier, emphasized: Boolean = false) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = if (emphasized) 0.85f else 0.5f))
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(date, style = MaterialTheme.typography.bodySmall, fontWeight = if (emphasized) FontWeight.Bold else FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
        Text(relativeText(timeMs - now), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.Center)
    }
}

/** Pasek przebiegu aktywności z kreską w miejscu maksimum. */
@Composable
private fun ActivityBar(o: ShowerOccurrence, now: Long, modifier: Modifier = Modifier) {
    val span = (o.endMs - o.startMs).toFloat()
    val progress = ((now - o.startMs) / span).coerceIn(0f, 1f)
    val peakAt = ((o.peakMs - o.startMs) / span).coerceIn(0f, 1f)
    val trackColor = MaterialTheme.colorScheme.surface
    val fillColor = MaterialTheme.colorScheme.primary
    val peakColor = MaterialTheme.colorScheme.error
    Box(modifier = modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(trackColor)) {
        Box(modifier = Modifier.fillMaxHeight().fillMaxWidth(progress).background(fillColor))
        Row(modifier = Modifier.fillMaxSize()) {
            if (peakAt > 0f) Spacer(Modifier.weight(peakAt))
            Box(modifier = Modifier.fillMaxHeight().width(3.dp).background(peakColor))
            if (peakAt < 1f) Spacer(Modifier.weight(1f - peakAt))
        }
    }
}

@Composable
private fun statusText(o: ShowerOccurrence, now: Long, nearPeak: Boolean): String = when {
    nearPeak -> stringResource(R.string.met_status_peak_now)
    now < o.startMs -> stringResource(R.string.met_status_starts, durationShort(o.startMs - now))
    now < o.peakMs -> stringResource(R.string.met_status_active_peak, durationShort(o.peakMs - now))
    else -> stringResource(R.string.met_status_after_peak, durationShort(o.endMs - now))
}

@Composable
private fun relativeText(deltaMs: Long): String =
    if (deltaMs >= 0) stringResource(R.string.met_in, durationShort(deltaMs))
    else stringResource(R.string.met_ago, durationShort(-deltaMs))

/** "5 godz." poniżej doby, wyżej pełne dni ("2 dni"). */
@Composable
private fun durationShort(ms: Long): String {
    val res = LocalResources.current
    return if (ms < DAY_MS) {
        stringResource(R.string.dur_hours, ((ms + HOUR_MS - 1) / HOUR_MS).toInt().coerceAtLeast(1))
    } else {
        val days = ((ms + DAY_MS / 2) / DAY_MS).toInt()
        res.getQuantityString(R.plurals.dur_days, days, days)
    }
}
