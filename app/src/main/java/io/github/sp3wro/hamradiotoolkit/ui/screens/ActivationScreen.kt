package io.github.sp3wro.hamradiotoolkit.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.sp3wro.hamradiotoolkit.R
import io.github.sp3wro.hamradiotoolkit.data.preferences.ActivationState
import io.github.sp3wro.hamradiotoolkit.data.preferences.UserPreferencesRepository
import io.github.sp3wro.hamradiotoolkit.ui.components.QsoDialog
import io.github.sp3wro.hamradiotoolkit.utils.Activations
import io.github.sp3wro.hamradiotoolkit.utils.Callsigns
import io.github.sp3wro.hamradiotoolkit.utils.LatLon
import io.github.sp3wro.hamradiotoolkit.utils.ParkActivation
import io.github.sp3wro.hamradiotoolkit.utils.ParkProgram
import io.github.sp3wro.hamradiotoolkit.utils.ParkRefs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Dzisiejsza data UTC; odświeża się sama, bo o północy UTC zaczyna się nowa aktywacja POTA. */
@Composable
internal fun rememberUtcDate(): String {
    fun today() = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
    var date by remember { mutableStateOf(today()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            date = today()
        }
    }
    return date
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivationScreen(
    repository: UserPreferencesRepository,
    stationCallsign: String,
    stationPosition: LatLon?,
    initialRef: String = "",
    onFindPlaces: () -> Unit = {},
    onSettingsClick: () -> Unit = {},
    viewModel: LoggerViewModel = viewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val logs by viewModel.logs.collectAsState()
    val message by viewModel.message.collectAsState()
    val saved by repository.activation.collectAsState(initial = null)
    val today = rememberUtcDate()
    var showQsoDialog by rememberSaveable { mutableStateOf(false) }
    var toExport by remember { mutableStateOf<ParkActivation?>(null) }

    val state = saved ?: return
    val defaultCall = stationCallsign.takeIf { it != "NOCALL" }.orEmpty()
    val call = state.callsign.ifBlank { defaultCall }
    val current = remember(logs, state.refs, today) { Activations.current(logs, state.refs, today) }
    val history = remember(logs) { Activations.fromLog(logs) }

    LaunchedEffect(message) {
        message?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            viewModel.consumeMessage()
        }
    }

    val createFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        toExport?.let { if (uri != null) viewModel.exportActivation(uri, it, call) }
        toExport = null
    }
    val export: (ParkActivation) -> Unit = { activation ->
        toExport = activation
        createFile.launch(Activations.fileName(call, activation))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.actv_title)) },
                actions = {
                    IconButton(onClick = onSettingsClick) {
                        Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.common_settings))
                    }
                }
            )
        },
        floatingActionButton = {
            if (state.active) {
                ExtendedFloatingActionButton(
                    onClick = { showQsoDialog = true },
                    // Rozwinięty przycisk nie podaje swojego tekstu czytnikom ekranu – nazwę niesie ikona
                    icon = { Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.log_add_qso)) },
                    text = { Text(stringResource(R.string.log_add_qso)) }
                )
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.active) {
                item(key = "call") {
                    Text(stringResource(R.string.actv_running, call.ifEmpty { "—" }), style = MaterialTheme.typography.bodyMedium)
                }
                items(current, key = { "c_${it.ref}" }) { CurrentCard(it) }
                item(key = "end") {
                    OutlinedButton(
                        onClick = { scope.launch { repository.saveActivation(ActivationState(callsign = state.callsign)) } },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.actv_end)) }
                }
            } else {
                item(key = "start") {
                    StartCard(initialRef, call, onFindPlaces) { refs, activationCall ->
                        scope.launch { repository.saveActivation(ActivationState(refs, activationCall)) }
                    }
                }
            }
            item(key = "history") {
                Text(stringResource(R.string.actv_history), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            if (history.isEmpty()) {
                item(key = "empty") {
                    Text(stringResource(R.string.actv_history_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(history, key = { "h_${it.ref}_${it.date}" }) { activation -> HistoryCard(activation) { export(activation) } }
        }
    }

    if (showQsoDialog) {
        QsoDialog(
            defaultFrequency = viewModel.lastFrequency,
            defaultMode = viewModel.lastMode,
            defaultRstSent = viewModel.lastRstSent,
            defaultRstRcvd = viewModel.lastRstRcvd,
            stationPosition = stationPosition,
            onDismissRequest = { showQsoDialog = false },
            onSave = { qso ->
                viewModel.addQso(qso)
                showQsoDialog = false
            }
        )
    }
}

@Composable
private fun StartCard(initialRef: String, call: String, onFindPlaces: () -> Unit, onStart: (String, String) -> Unit) {
    var refs by rememberSaveable { mutableStateOf(initialRef.uppercase()) }
    var callsign by rememberSaveable { mutableStateOf(call) }
    val refsValid = ParkRefs.isValidList(refs)
    val callValid = Callsigns.isValidAmateur(callsign.trim())
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.actv_intro), style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = refs,
                onValueChange = { refs = it.uppercase() },
                label = { Text(stringResource(R.string.actv_refs)) },
                placeholder = { Text("SP-0012, SPFF-0001") },
                supportingText = { Text(stringResource(R.string.actv_refs_hint)) },
                isError = refs.isNotBlank() && !refsValid,
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = callsign,
                onValueChange = { callsign = it.uppercase().trim() },
                label = { Text(stringResource(R.string.actv_call)) },
                isError = callsign.isNotBlank() && !callValid,
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { onStart(ParkRefs.normalize(refs), callsign.trim()) },
                enabled = refsValid && callValid,
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.actv_start)) }
            TextButton(onClick = onFindPlaces) { Text(stringResource(R.string.actv_find)) }
        }
    }
}

@Composable
private fun CurrentCard(activation: ParkActivation) {
    val required = activation.program.requiredQso
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = if (activation.completed) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        else CardDefaults.cardColors()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProgramBadge(activation.program.name)
                Spacer(Modifier.width(8.dp))
                Text(activation.ref, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("${activation.progress} / $required", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            LinearProgressIndicator(
                progress = { (activation.progress.toFloat() / required).coerceAtMost(1f) },
                modifier = Modifier.fillMaxWidth(),
                // Domyślne tło jest w kolorze akcentu i pusty pasek wyglądał na pełny
                trackColor = MaterialTheme.colorScheme.outlineVariant,
                drawStopIndicator = {}
            )
            Text(
                if (activation.completed) stringResource(R.string.actv_done) else stringResource(R.string.actv_missing, required - activation.progress),
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold
            )
            Text(
                stringResource(R.string.actv_today, activation.validQso, activation.parkToPark),
                style = MaterialTheme.typography.bodySmall
            )
            val rule = if (activation.program == ParkProgram.POTA) R.string.actv_rule_pota else R.string.actv_rule_wwff
            Text(stringResource(rule), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HistoryCard(activation: ParkActivation, onExport: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("${activation.ref}  •  ${activation.date}", fontWeight = FontWeight.SemiBold)
                Text(
                    stringResource(R.string.actv_today, activation.validQso, activation.parkToPark) +
                        "  •  ${activation.progress}/${activation.program.requiredQso}" + if (activation.completed) " ✓" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onExport) {
                Icon(Icons.Filled.Download, contentDescription = stringResource(R.string.actv_export))
            }
        }
    }
}
