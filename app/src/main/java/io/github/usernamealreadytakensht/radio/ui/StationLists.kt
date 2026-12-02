@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.usernamealreadytakensht.radio.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.usernamealreadytakensht.radio.Favorite
import io.github.usernamealreadytakensht.radio.web.Station

/** One line of a [StationSheet]. */
internal class StationEntry(
    val key: String,
    val name: String,
    val detail: String,
    /** Address of the station's logo, for a webradio. */
    val logo: String? = null,
    val play: () -> Unit,
    val remove: () -> Unit,
)

internal fun Favorite.entry(onPlay: (Favorite) -> Unit, onRemove: (Favorite) -> Unit) = StationEntry(
    key = key,
    name = name,
    detail = when (this) {
        is Favorite.Web -> station.details
        is Favorite.Tuned -> formatFrequency(mode, frequencyHz).takeIf { it != name }.orEmpty()
        is Favorite.Dab -> "${station.ensemble} · channel ${station.channel}"
    },
    logo = (this as? Favorite.Web)?.station?.favicon,
    play = { onPlay(this) },
    remove = { onRemove(this) },
)

internal fun Station.entry(onPlay: (Station) -> Unit, onRemove: (Station) -> Unit) =
    StationEntry(uuid, name, details, favicon, { onPlay(this) }, { onRemove(this) })

/** Opens a list of stations kept aside (favourites, recent ones); shows how many there are. */
@Composable
internal fun ListButton(icon: ImageVector, label: String, count: Int, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick) {
        Icon(icon, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("$label · $count")
    }
}

/** A list of stations in a sheet: a tap plays and closes, the cross takes the station out. */
@Composable
internal fun StationSheet(
    title: String,
    entries: List<StationEntry>,
    logos: Boolean,
    removeLabel: String,
    onDismiss: () -> Unit,
    onClear: (() -> Unit)? = null,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Row(Modifier.padding(start = 24.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (onClear != null) TextButton(onClick = onClear, enabled = entries.isNotEmpty()) { Text("Clear") }
        }
        if (entries.isEmpty()) {
            Text("Nothing here yet.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            items(entries, key = { it.key }) { e ->
                ListItem(
                    headlineContent = { Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = if (e.detail.isEmpty()) null else ({ Text(e.detail, maxLines = 1, overflow = TextOverflow.Ellipsis) }),
                    leadingContent = { StationLogo(e.logo, e.name, false, logos) },
                    trailingContent = {
                        IconButton(onClick = e.remove) { Icon(RadioIcons.Close, contentDescription = "$removeLabel: ${e.name}") }
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable {
                        e.play()
                        onDismiss()
                    },
                )
            }
        }
    }
}
