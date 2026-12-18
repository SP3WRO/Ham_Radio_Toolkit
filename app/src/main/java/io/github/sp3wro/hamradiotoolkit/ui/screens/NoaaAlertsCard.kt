package io.github.sp3wro.hamradiotoolkit.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.sp3wro.hamradiotoolkit.R
import io.github.sp3wro.hamradiotoolkit.background.NoaaAlertKind
import io.github.sp3wro.hamradiotoolkit.background.NoaaStormAlert
import io.github.sp3wro.hamradiotoolkit.background.NoaaStormTopic
import io.github.sp3wro.hamradiotoolkit.utils.UiLocale
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone

private const val SWPC_ALERTS_PAGE = "https://www.swpc.noaa.gov/products/alerts-watches-and-warnings"

/** Panel ostrzeżeń NOAA SWPC o burzach (geomagnetycznych, zanikach radiowych, radiacyjnych) – zakładka KF. */
@Composable
fun NoaaAlertsCard(alerts: List<NoaaStormAlert>?, error: String?) {
    val context = LocalContext.current
    val now = System.currentTimeMillis()
    val active = alerts?.filter { !it.isExpired(now) }.orEmpty()
    val strongest = active.maxOfOrNull { it.severity } ?: -1
    val container = when {
        strongest >= 2 -> MaterialTheme.colorScheme.errorContainer
        active.isNotEmpty() -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val onContainer = when {
        strongest >= 2 -> MaterialTheme.colorScheme.onErrorContainer
        active.isNotEmpty() -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    var showPast by rememberSaveable { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp).animateContentSize(),
        colors = CardDefaults.cardColors(containerColor = container, contentColor = onContainer)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (active.isEmpty()) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.prop_noaa_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
            }

            when {
                alerts == null && error == null -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                alerts == null -> Text(error.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                else -> {
                    val past = alerts.filter { it.isExpired(now) }
                    if (active.isEmpty()) {
                        Text(stringResource(R.string.prop_noaa_none), style = MaterialTheme.typography.bodyMedium)
                    }
                    active.forEach { NoaaAlertRow(it, now) }
                    if (past.isNotEmpty()) {
                        TextButton(onClick = { showPast = !showPast }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                            Text(
                                if (showPast) stringResource(R.string.prop_noaa_hide_past)
                                else stringResource(R.string.prop_noaa_show_past, past.size),
                                color = onContainer
                            )
                        }
                        if (showPast) past.forEach { NoaaAlertRow(it, now) }
                    }
                    error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            }

            TextButton(
                onClick = { openUrl(context, SWPC_ALERTS_PAGE) },
                contentPadding = PaddingValues(horizontal = 0.dp)
            ) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp), tint = onContainer)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.common_source_value, "NOAA SWPC"), color = onContainer,
                    style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun NoaaAlertRow(alert: NoaaStormAlert, now: Long) {
    var expanded by rememberSaveable(alert.productId, alert.issuedMs) { mutableStateOf(false) }
    val expired = alert.isExpired(now)
    val time = SimpleDateFormat("dd.MM HH:mm", UiLocale).apply { timeZone = TimeZone.getTimeZone("UTC") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (expired) 0.6f else 1f)
            .clip(RoundedCornerShape(8.dp))
            .clickable { expanded = !expanded }
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.55f))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            alert.level?.let {
                LevelBadge(it, alert.severity)
                Spacer(Modifier.width(8.dp))
            }
            Text(
                "${stringResource(kindLabel(alert.kind))} • ${stringResource(topicLabel(alert.topic))}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
        }
        Text(alert.headline, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        alert.forecast?.let {
            Text(stringResource(R.string.prop_noaa_forecast, it), style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface)
        }
        impactHint(alert)?.let {
            Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
        }
        Text(
            buildString {
                append(stringResource(R.string.prop_noaa_issued, time.format(Date(alert.issuedMs))))
                alert.validToMs?.let { append(" • ").append(stringResource(R.string.prop_noaa_valid_to, time.format(Date(it)))) }
                if (expired) append(" • ").append(stringResource(R.string.prop_noaa_expired))
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (expanded) {
            Text(alert.message, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun LevelBadge(level: String, severity: Int) {
    val color = when {
        severity >= 3 -> Color(0xFFC62828)
        severity == 2 -> Color(0xFFE65100)
        severity == 1 -> Color(0xFFF9A825)
        else -> Color(0xFF607D8B)
    }
    Box(
        modifier = Modifier.background(color, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        Text(level, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
    }
}

private fun kindLabel(kind: NoaaAlertKind): Int = when (kind) {
    NoaaAlertKind.WATCH -> R.string.prop_noaa_kind_watch
    NoaaAlertKind.WARNING -> R.string.prop_noaa_kind_warning
    NoaaAlertKind.EXTENDED_WARNING -> R.string.prop_noaa_kind_extended
    NoaaAlertKind.ALERT -> R.string.prop_noaa_kind_alert
    NoaaAlertKind.CONTINUED_ALERT -> R.string.prop_noaa_kind_continued
    NoaaAlertKind.SUMMARY -> R.string.prop_noaa_kind_summary
}

private fun topicLabel(topic: NoaaStormTopic): Int = when (topic) {
    NoaaStormTopic.GEOMAGNETIC -> R.string.prop_noaa_topic_geomagnetic
    NoaaStormTopic.RADIO_BLACKOUT -> R.string.prop_noaa_topic_blackout
    NoaaStormTopic.RADIATION -> R.string.prop_noaa_topic_radiation
}

/** Co komunikat oznacza dla łączności KF/UKF. */
private fun impactHint(alert: NoaaStormAlert): Int? = when (alert.topic) {
    NoaaStormTopic.GEOMAGNETIC -> when {
        alert.severity >= 3 -> R.string.sw_kp7
        alert.severity == 2 -> R.string.sw_kp6
        alert.severity == 1 -> R.string.sw_kp5
        else -> R.string.sw_elevated
    }
    NoaaStormTopic.RADIO_BLACKOUT -> R.string.prop_noaa_hint_blackout
    NoaaStormTopic.RADIATION -> R.string.prop_noaa_hint_radiation
}
