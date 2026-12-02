@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package io.github.usernamealreadytakensht.radio.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.usernamealreadytakensht.radio.RadioController
import io.github.usernamealreadytakensht.radio.WebState
import io.github.usernamealreadytakensht.radio.countryName
import io.github.usernamealreadytakensht.radio.web.RadioBrowser
import io.github.usernamealreadytakensht.radio.web.StationOrder

/** One choice of a [PickDialog]: what is kept, what is shown, and a detail on the right. */
private class Pick(val value: String?, val label: String, val detail: String = "")

/** The filters of the station directory, in a sheet over the Webradio tab. */
@Composable
internal fun WebFiltersSheet(s: WebState, vm: RadioController, onDismiss: () -> Unit) {
    var picking by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { vm.loadFilterLists() }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Filters", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = vm::resetFilters, enabled = s.activeFilters > 0) { Text("Reset") }
            }

            FilterRow("Country", if (s.countryOnly) countryName(s.countryCode) else "World") { picking = "country" }
            FilterRow("Language", s.language?.replaceFirstChar { it.uppercase() } ?: "Any") { picking = "language" }

            // One genre at a time; a second tap drops it.
            Label("Genre")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (genre in RadioBrowser.GENRES) {
                    FilterChip(
                        selected = s.genre == genre,
                        onClick = { vm.toggleGenre(genre) },
                        label = { Text(genre.replaceFirstChar { it.uppercase() }) },
                    )
                }
            }

            Label("Quality")
            ChoiceGroup(listOf(0, 96, 128, 192), s.minBitrate, { if (it == 0) "Any" else "$it kb/s +" }, vm::setMinBitrate)

            Label("Sort by")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (order in StationOrder.entries) {
                    FilterChip(selected = s.order == order, onClick = { vm.setOrder(order) }, label = { Text(order.label) })
                }
            }
        }
    }

    when (picking) {
        "country" -> PickDialog(
            title = "Country",
            loading = s.listsLoading,
            choices = listOf(Pick(null, "World")) +
                s.countries.map { Pick(it.code, countryName(it.code), "${it.stations}") }.sortedBy { it.label },
            onPick = { vm.setCountry(it) },
            onDismiss = { picking = null },
        )
        "language" -> PickDialog(
            title = "Language",
            loading = s.listsLoading,
            choices = listOf(Pick(null, "Any")) + s.languages.map { Pick(it, it.replaceFirstChar { c -> c.uppercase() }) },
            onPick = { vm.setLanguage(it) },
            onDismiss = { picking = null },
        )
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
}

/** A filter with many possible values: its name, the current one, and a tap to change it. */
@Composable
private fun FilterRow(title: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Text(value, color = MaterialTheme.colorScheme.primary)
    }
}

/** A long list to pick from, narrowed by typing. */
@Composable
private fun PickDialog(
    title: String,
    loading: Boolean,
    choices: List<Pick>,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val shown = if (query.isBlank()) choices else choices.filter { it.label.contains(query.trim(), ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.fillMaxWidth().height(360.dp)) {
                    items(shown, key = { it.value ?: "" }) { choice ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onPick(choice.value); onDismiss() }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(choice.label, modifier = Modifier.weight(1f))
                            Text(choice.detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (loading) {
                        item { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { LoadingIndicator() } }
                    } else if (choices.size <= 1) {
                        item { Text("The list could not be loaded.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
