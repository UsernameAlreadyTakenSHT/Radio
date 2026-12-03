@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.usernamealreadytakensht.radio.ui

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.usernamealreadytakensht.radio.AlarmConfig
import io.github.usernamealreadytakensht.radio.Favorite
import io.github.usernamealreadytakensht.radio.RadioController
import java.util.Calendar
import java.util.Date

/** "today at 07:00" or "tomorrow at 07:00", for the next time of [alarm]. */
@Composable
private fun nextRing(alarm: AlarmConfig): String {
    val context = LocalContext.current
    val now = System.currentTimeMillis()
    val at = alarm.nextTime(now)
    val today = Calendar.getInstance().get(Calendar.DAY_OF_YEAR)
    val day = Calendar.getInstance().apply { timeInMillis = at }.get(Calendar.DAY_OF_YEAR)
    return (if (day == today) "today" else "tomorrow") + " at " + DateFormat.getTimeFormat(context).format(Date(at))
}

/** The alarm in one line, for the closed Settings group. */
@Composable
internal fun alarmSummary(vm: RadioController): String {
    val alarm by vm.alarm.collectAsStateWithLifecycle()
    val choices by vm.alarmChoices.collectAsStateWithLifecycle()
    val station = choices.firstOrNull { it.key == alarm.favoriteKey }
    return if (alarm.enabled && station != null) "${station.name} ${nextRing(alarm)}" else "Off"
}

/** The alarm in Settings: on or off, the time, the station, every day or once. */
@Composable
internal fun AlarmSettings(vm: RadioController) {
    val alarm by vm.alarm.collectAsStateWithLifecycle()
    val choices by vm.alarmChoices.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val station = choices.firstOrNull { it.key == alarm.favoriteKey }
    var pickTime by remember { mutableStateOf(false) }
    var pickStation by remember { mutableStateOf(false) }

    run {
        SwitchRow(
            "Wake up with a station",
            when {
                choices.isEmpty() -> "Add a webradio favourite first: the alarm starts one of them"
                station == null -> "Choose a station below"
                alarm.enabled -> "Starts ${station.name} ${nextRing(alarm)}"
                else -> "Off"
            },
            alarm.enabled && station != null,
        ) { on -> if (station != null) vm.setAlarm { it.copy(enabled = on) } }
        ValueRow("Time", DateFormat.getTimeFormat(context).format(Date(alarm.nextTime(System.currentTimeMillis())))) { pickTime = true }
        ValueRow("Station", station?.name ?: "None", enabled = choices.isNotEmpty()) { pickStation = true }
        SwitchRow("Every day", "Otherwise the alarm turns itself off after it has rung", alarm.daily) { on ->
            vm.setAlarm { it.copy(daily = on) }
        }
        Text(
            "The app does not have to be open. The station plays at the alarm volume of the phone, and nothing rings " +
                "instead if the station cannot be reached. Webradio favourites only.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (pickTime) {
        val state = rememberTimePickerState(alarm.hour, alarm.minute, DateFormat.is24HourFormat(context))
        AlertDialog(
            onDismissRequest = { pickTime = false },
            confirmButton = {
                TextButton(onClick = {
                    vm.setAlarm { it.copy(hour = state.hour, minute = state.minute) }
                    pickTime = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { pickTime = false }) { Text("Cancel") } },
            text = { TimePicker(state) },
        )
    }
    if (pickStation) {
        AlertDialog(
            onDismissRequest = { pickStation = false },
            confirmButton = { TextButton(onClick = { pickStation = false }) { Text("Cancel") } },
            title = { Text("Station") },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(choices, key = { it.key }) { f ->
                        Text(
                            f.name,
                            Modifier.fillMaxWidth().clickable {
                                vm.setAlarm { it.copy(favoriteKey = f.key) }
                                pickStation = false
                            }.padding(vertical = 14.dp),
                        )
                    }
                }
            },
        )
    }
}

/** A setting with a value on the right; a tap changes it. */
@Composable
private fun ValueRow(title: String, value: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f))
        Text(value, color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
