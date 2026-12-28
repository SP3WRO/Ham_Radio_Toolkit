package io.github.sp3wro.hamradiotoolkit.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.sp3wro.hamradiotoolkit.R
import io.github.sp3wro.hamradiotoolkit.data.network.AprsParser
import io.github.sp3wro.hamradiotoolkit.utils.AprsSymbols

/** Wiersz ustawień z bieżącą ikoną APRS; dotknięcie otwiera okno wyboru. */
@Composable
fun AprsSymbolItem(title: String, code: String, onSave: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SettingsItem(
        title = title,
        summary = AprsSymbols.nameOf(code)?.let { stringResource(it) } ?: stringResource(R.string.aprs_icon_desc, code),
        onClick = { open = true },
        trailing = if (AprsParser.isValidSymbolCode(code)) ({ SymbolTile(code) }) else null
    )
    if (open) {
        AprsSymbolDialog(title, code, onDismiss = { open = false }) {
            onSave(it)
            open = false
        }
    }
}

/** Siatka ikon i pole na własny kod to jeden wybór: dotknięcie ikony wpisuje jej kod, a wpisany kod zaznacza ikonę. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AprsSymbolDialog(title: String, current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var code by rememberSaveable { mutableStateOf(current) }
    var group by rememberSaveable {
        mutableIntStateOf(
            when {
                AprsSymbols.nameOf(current) != null -> 0
                current in AprsSymbols.primary -> 1
                current in AprsSymbols.secondary -> 2
                else -> 0
            }
        )
    }
    val valid = AprsParser.isValidSymbolCode(code)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = code,
                        onValueChange = { if (it.length <= 2) code = it },
                        label = { Text(stringResource(R.string.settings_aprs_icon_custom)) },
                        supportingText = {
                            Text(stringResource(if (valid) R.string.settings_aprs_icon_custom_desc else R.string.settings_aprs_icon_custom_invalid))
                        },
                        isError = !valid,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    Box(modifier = Modifier.padding(top = 12.dp).size(48.dp)) { if (valid) SymbolTile(code, large = true) }
                }
                // Zakładki bez bocznych marginesów – trzy nazwy mieszczą się w jednym wierszu okna
                SecondaryTabRow(selectedTabIndex = group, containerColor = Color.Transparent) {
                    listOf(R.string.aprs_sym_popular, R.string.aprs_sym_primary, R.string.aprs_sym_secondary).forEachIndexed { index, label ->
                        Tab(
                            selected = group == index,
                            onClick = { group = index },
                            unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text(stringResource(label), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                // Osobna siatka dla każdej grupy, żeby zmiana grupy zaczynała od góry
                key(group) {
                    val codes = when (group) {
                        0 -> AprsSymbols.popular.map { it.first }
                        1 -> AprsSymbols.primary
                        else -> AprsSymbols.secondary
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(if (group == 0) 80.dp else 52.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        items(codes, key = { it }) { item -> SymbolCell(item, item == code, showName = group == 0) { code = item } }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { onSave(code) }) { Text(stringResource(R.string.common_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } }
    )
}

@Composable
private fun SymbolCell(code: String, selected: Boolean, showName: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .clip(shape)
            .then(if (selected) Modifier.background(MaterialTheme.colorScheme.primaryContainer).border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        SymbolTile(code)
        val name = if (showName) AprsSymbols.nameOf(code)?.let { stringResource(it) } else null
        Text(
            name ?: code,
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
            minLines = if (showName) 2 else 1,
            maxLines = if (showName) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Ikona na jasnym tle – część symboli jest czarna i ginęłaby w ciemnym motywie. */
@Composable
private fun SymbolTile(code: String, large: Boolean = false) {
    Box(
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xFFF1F1F1)).padding(4.dp),
        contentAlignment = Alignment.Center
    ) { AprsSymbolPreview(code, size = if (large) 40.dp else 32.dp) }
}
