package co.camilo.transmicrone.ui.setup

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import co.camilo.transmicrone.R
import co.camilo.transmicrone.domain.BoardWindow
import co.camilo.transmicrone.ui.common.SegmentedRow
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DefaultWindow = BoardWindow(LocalTime.of(6, 0), LocalTime.of(9, 0))

/** Optional hours in which the app opens on this board. The times appear once the switch is on. */
@Composable
internal fun BoardWindowFields(window: BoardWindow?, onWindow: (BoardWindow?) -> Unit, onPickTime: (start: Boolean) -> Unit) {
    // Turning the switch off and on again keeps the times already chosen.
    var lastWindow by remember { mutableStateOf(window ?: DefaultWindow) }
    if (window != null) lastWindow = window
    val rows = if (window == null) 1 else 3
    Column {
        SegmentedRow(0, rows, stringResource(R.string.board_window),
            supporting = stringResource(R.string.board_window_body),
            rowModifier = Modifier.toggleable(window != null, role = Role.Switch,
                onValueChange = { onWindow(if (it) lastWindow else null) })) {
            Switch(checked = window != null, onCheckedChange = null, modifier = Modifier.padding(end = 8.dp))
        }
        if (window != null) {
            TimeRow(1, rows, stringResource(R.string.board_window_start), window.start) { onPickTime(true) }
            TimeRow(2, rows, stringResource(R.string.board_window_end), window.end, supporting = when {
                window.allDay -> stringResource(R.string.board_window_all_day)
                window.crossesMidnight -> stringResource(R.string.board_window_next_day)
                else -> null
            }) { onPickTime(false) }
        }
    }
}

/** Belongs to the screen, not the list: rotating can scroll the rows away while a time is being picked. */
@Composable
internal fun BoardWindowTimeDialog(window: BoardWindow, start: Boolean, onDismiss: () -> Unit, onWindow: (BoardWindow) -> Unit) {
    TimeDialog(
        title = stringResource(if (start) R.string.board_window_start else R.string.board_window_end),
        initial = if (start) window.start else window.end,
        onDismiss = onDismiss,
        onPick = { time ->
            onDismiss()
            onWindow(if (start) window.copy(start = time) else window.copy(end = time))
        },
    )
}

@Composable
private fun TimeRow(index: Int, count: Int, title: String, time: LocalTime, supporting: String? = null, onClick: () -> Unit) {
    val pattern = if (DateFormat.is24HourFormat(LocalContext.current)) "HH:mm" else "h:mm a"
    SegmentedRow(index, count, title, supporting = supporting,
        rowModifier = Modifier.clickable(role = Role.Button, onClick = onClick)) {
        Text(time.format(DateTimeFormatter.ofPattern(pattern, Locale.forLanguageTag("es-CO"))),
            style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(end = 8.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(title: String, initial: LocalTime, onDismiss: () -> Unit, onPick: (LocalTime) -> Unit) {
    val time = rememberTimePickerState(initial.hour, initial.minute, DateFormat.is24HourFormat(LocalContext.current))
    // The clock face does not fit a short window; the number fields do.
    val height = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val clockFits = height >= TimePickerDialogDefaults.MinHeightForTimePicker
    var typing by rememberSaveable { mutableStateOf(false) }
    val mode = if (clockFits && !typing) TimePickerDisplayMode.Picker else TimePickerDisplayMode.Input
    TimePickerDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.labelLarge) },
        confirmButton = {
            TextButton(onClick = { onPick(LocalTime.of(time.hour, time.minute)) }) {
                Text(stringResource(R.string.board_window_accept))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        modeToggleButton = {
            if (clockFits) TimePickerDialogDefaults.DisplayModeToggle(
                onDisplayModeChange = { typing = !typing }, displayMode = mode,
            )
        },
    ) {
        if (mode == TimePickerDisplayMode.Picker) TimePicker(time) else TimeInput(time)
    }
}
