@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package io.github.usernamealreadytakensht.radio.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TextButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.usernamealreadytakensht.radio.AmBandwidth
import io.github.usernamealreadytakensht.radio.BANDS_MAX_HZ
import io.github.usernamealreadytakensht.radio.BANDS_MIN_HZ
import io.github.usernamealreadytakensht.radio.Band
import io.github.usernamealreadytakensht.radio.Demod
import io.github.usernamealreadytakensht.radio.formatHz
import io.github.usernamealreadytakensht.radio.formatStep
import io.github.usernamealreadytakensht.radio.stepChoices
import io.github.usernamealreadytakensht.radio.BuiltInFm
import io.github.usernamealreadytakensht.radio.DabState
import io.github.usernamealreadytakensht.radio.Favorite
import io.github.usernamealreadytakensht.radio.RadioController
import io.github.usernamealreadytakensht.radio.Region
import io.github.usernamealreadytakensht.radio.RegionChoice
import io.github.usernamealreadytakensht.radio.SdrSource
import io.github.usernamealreadytakensht.radio.SeekSensitivity
import io.github.usernamealreadytakensht.radio.SdrState
import io.github.usernamealreadytakensht.radio.countryName
import io.github.usernamealreadytakensht.radio.dialBand
import io.github.usernamealreadytakensht.radio.tuningBand
import io.github.usernamealreadytakensht.radio.sdr.RtlSdrDriver
import io.github.usernamealreadytakensht.radio.sdr.SdrMode
import io.github.usernamealreadytakensht.radio.web.ProxyType
import io.github.usernamealreadytakensht.radio.RECENT_STATIONS
import io.github.usernamealreadytakensht.radio.web.RadioBrowser
import java.util.Locale
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private data class Dest(val label: String, val icon: ImageVector)

private val TABS = listOf(
    Dest("Webradio", RadioIcons.Web),
    Dest("DAB+", RadioIcons.Antenna),
    Dest("FM", RadioIcons.Radio),
    Dest("AM", RadioIcons.Waves),
    Dest("Settings", RadioIcons.Tune),
)


internal fun formatSize(bytes: Long): String = when {
    bytes <= 0 -> "empty"
    bytes < 1024 * 1024 -> "${maxOf(1, bytes / 1024)} kB"
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

fun formatFrequency(mode: SdrMode, hz: Long): String = when (mode) {
    SdrMode.FM -> String.format(Locale.US, "%.1f MHz", hz / 1e6)
    SdrMode.AM -> formatHz(hz)
}

@Composable
fun RadioApp() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val context = LocalContext.current
    val vm = remember { RadioController.get(context) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        // Notifications: webradio controls, and the "listening" one for FM, AM and DAB+.
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // The "Driver app" source: that app opens the USB key and serves it as rtl_tcp.
    val driver = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        vm.onDriverResult(if (result.resultCode == Activity.RESULT_OK) null else RtlSdrDriver.errorMessage(result.data))
    }
    val driverRequest by vm.driverRequest.collectAsStateWithLifecycle()
    val moreBands by remember { vm.sdr.map { it.moreBands }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(vm.sdr.value.moreBands)
    LaunchedEffect(driverRequest) {
        if (driverRequest) {
            try {
                driver.launch(RtlSdrDriver.intent())
            } catch (_: ActivityNotFoundException) {
                vm.onDriverResult("Install the \"RTL-SDR driver\" app (${RtlSdrDriver.PACKAGE}), or choose a network rtl_tcp server in Settings.")
            }
        }
    }

    Scaffold(
        bottomBar = {
            Column {
                NowPlayingBar(vm)
                // Bottom navigation: the four sources and the settings within thumb reach.
                ShortNavigationBar {
                    TABS.forEachIndexed { index, dest ->
                        ShortNavigationBarItem(
                            selected = tab == index,
                            onClick = { tab = index },
                            icon = { Icon(dest.icon, contentDescription = null) },
                            // The AM tab is "More bands" when the setting is on.
                            label = { Text(if (moreBands && dest.label == "AM") "More bands" else dest.label, maxLines = 1) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                0 -> WebTab(vm)
                1 -> DabTab(vm)
                2 -> SdrTab(vm, SdrMode.FM)
                3 -> SdrTab(vm, SdrMode.AM)
                else -> SettingsTab(vm)
            }
        }
    }
}

/** What is playing, above the navigation bar: sleep timer and stop. */
@Composable
private fun NowPlayingBar(vm: RadioController) {
    val web by vm.nowPlaying.collectAsStateWithLifecycle()
    val sdr by vm.sdr.collectAsStateWithLifecycle()
    val dab by vm.dabState.collectAsStateWithLifecycle()
    val sleepAt by vm.sleepAt.collectAsStateWithLifecycle()
    val mode = sdr.activeMode
    val playingDab = dab.playing
    val connecting = (mode != null && sdr.connecting) || (playingDab != null && dab.connecting)
    val (title, subtitle) = when {
        mode != null -> {
            // With RDS: the station's name and text, the frequency moving to the second line.
            val rds = sdr.rdsInfo.takeIf { mode == SdrMode.FM }
            val frequency = formatFrequency(mode, sdr.frequency(mode))
            val state = sdr.label(mode) + (if (sdr.stereo) " · stereo" else "") + (if (connecting) " · connecting…" else "")
            (rds?.name ?: frequency) to (rds?.text ?: if (rds?.name != null) "$frequency · $state" else state)
        }
        playingDab != null -> playingDab.label to
            (dab.status?.text ?: ("${dab.status?.standard ?: "DAB+"} · ${playingDab.ensemble}" + (if (connecting) " · connecting…" else "")))
        web != null -> web!!.let { np -> (np.station ?: "Webradio") to (np.error ?: np.title ?: "Webradio") }
        else -> null to null
    }
    AnimatedVisibility(visible = title != null) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (connecting) {
                    LoadingIndicator(Modifier.size(40.dp))
                } else {
                    Box(
                        Modifier.size(40.dp).clip(MaterialShapes.Cookie9Sided.toShape())
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(RadioIcons.Play, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(20.dp))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title ?: "", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(subtitle ?: "", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                SleepTimerButton(sleepAt, vm::setSleepTimer)
                FilledIconButton(onClick = vm::stopAll, shapes = IconButtonDefaults.shapes()) {
                    Icon(RadioIcons.Stop, contentDescription = "Stop")
                }
            }
        }
    }
}

@Composable
private fun SleepTimerButton(sleepAt: Long?, onSet: (Int?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    // The remaining time is redrawn as it runs down, whatever plays.
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(sleepAt) {
        while (sleepAt != null) {
            now = SystemClock.elapsedRealtime()
            delay(10_000)
        }
    }
    Box {
        if (sleepAt == null) {
            IconButton(onClick = { open = true }) { Icon(RadioIcons.Bedtime, contentDescription = "Sleep timer") }
        } else {
            val minutes = ((sleepAt - now) / 60_000 + 1).coerceAtLeast(1)
            AssistChip(
                onClick = { open = true },
                label = { Text("$minutes min") },
                leadingIcon = { Icon(RadioIcons.Bedtime, null, Modifier.size(18.dp)) },
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (m in listOf(15, 30, 45, 60, 90)) {
                DropdownMenuItem(text = { Text("Stop in $m min") }, onClick = { onSet(m); open = false })
            }
            if (sleepAt != null) DropdownMenuItem(text = { Text("Turn off") }, onClick = { onSet(null); open = false })
        }
    }
}

/** The button that opens the favourites of one source, when there are any. */
@Composable
private fun FavoritesButton(favorites: List<Favorite>, vm: RadioController, logos: Boolean = false, modifier: Modifier = Modifier) {
    if (favorites.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(false) }
    Box(modifier) { ListButton(RadioIcons.Star, "Favourites", favorites.size) { open = true } }
    if (open) {
        StationSheet(
            title = "Favourites",
            entries = favorites.map { it.entry(vm::playFavorite, vm::toggleFavorite) },
            logos = logos,
            removeLabel = "Remove from favourites",
            onDismiss = { open = false },
        )
    }
}

@Composable
private fun Star(on: Boolean, onToggle: () -> Unit) {
    IconButton(onClick = onToggle) {
        Icon(
            if (on) RadioIcons.Star else RadioIcons.StarOutline,
            contentDescription = if (on) "Remove from favourites" else "Add to favourites",
            tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A round "avatar" in an Expressive shape, with the station's initial. */
@Composable
internal fun StationBadge(name: String, highlighted: Boolean) {
    val shape = if (highlighted) MaterialShapes.Sunny else MaterialShapes.Cookie9Sided
    Box(
        Modifier.size(40.dp).clip(shape.toShape()).background(
            if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.trim().firstOrNull()?.uppercase() ?: "?",
            style = MaterialTheme.typography.titleMedium,
            color = if (highlighted) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

/** The station's logo once it has loaded, its initial meanwhile or when it has none. */
@Composable
internal fun StationLogo(url: String?, name: String, highlighted: Boolean, enabled: Boolean) {
    val wanted = url.takeIf { enabled }
    val image by produceState(wanted?.let(Logos::cached), wanted) {
        if (wanted != null && value == null) value = Logos.load(wanted)
    }
    val bitmap = image
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(40.dp).clip(MaterialTheme.shapes.small),
        )
    } else {
        StationBadge(name, highlighted)
    }
}

/** Connected button group: one choice among a few, à la segmented button. */
@Composable
internal fun <T> ChoiceGroup(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        options.forEachIndexed { index, option ->
            ToggleButton(
                checked = option == selected,
                onCheckedChange = { onSelect(option) },
                modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                // Unchecked options stand out from the card behind them.
                colors = ToggleButtonDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
            ) {
                Text(label(option), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

/**
 * A group of settings that opens at a tap. Closed, it shows [summary], what is set, in one
 * line: the page is then a short list, with no scrolling.
 */
@Composable
private fun SettingsGroup(title: String, summary: String, open: Boolean, onToggle: () -> Unit, content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Close $title" else "Open $title", onClick = onToggle)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (!open) {
                    Text(
                        summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(RadioIcons.ExpandMore, contentDescription = null, modifier = Modifier.rotate(if (open) 180f else 0f))
        }
        AnimatedVisibility(open) {
            Column(
                Modifier.padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) { content() }
        }
    }
}

@Composable
private fun WebTab(vm: RadioController) {
    val s by vm.web.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val now by vm.nowPlaying.collectAsStateWithLifecycle()
    val keys = favorites.map { it.key }.toSet()
    val recents by vm.recents.collectAsStateWithLifecycle()
    var filters by rememberSaveable { mutableStateOf(false) }
    var recent by rememberSaveable { mutableStateOf(false) }
    if (filters) WebFiltersSheet(s, vm) { filters = false }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = s.query,
                onValueChange = vm::setQuery,
                placeholder = { Text("Search for a station") },
                leadingIcon = { Icon(RadioIcons.Search, null) },
                singleLine = true,
                shape = MaterialTheme.shapes.extraLarge,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.search() }),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            FilledIconButton(
                onClick = vm::search,
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.size(IconButtonDefaults.mediumContainerSize()),
            ) { Icon(RadioIcons.Search, contentDescription = "Search") }
        }
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                ChoiceGroup(listOf(true, false), s.countryOnly, { if (it) countryName(s.countryCode) else "World" }, vm::setCountryOnly)
            }
            Spacer(Modifier.width(8.dp))
            // Genre, country, language, quality and order; the badge counts those that are set.
            BadgedBox(badge = { if (s.activeFilters > 0) Badge { Text("${s.activeFilters}") } }) {
                FilledTonalIconButton(onClick = { filters = true }) { Icon(RadioIcons.Filter, contentDescription = "Filters") }
            }
        }
        val webFavorites = favorites.filterIsInstance<Favorite.Web>()
        if (webFavorites.isNotEmpty() || recents.isNotEmpty()) {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FavoritesButton(webFavorites, vm, s.logos)
                if (recents.isNotEmpty()) ListButton(RadioIcons.History, "Recent", recents.size) { recent = true }
            }
        }
        if (recent) {
            StationSheet(
                title = "Recent stations",
                entries = recents.map { it.entry(vm::playWeb, vm::removeRecent) },
                logos = s.logos,
                removeLabel = "Remove from the recent stations",
                onDismiss = { recent = false },
                onClear = vm::clearRecents,
            )
        }
        if (s.loading) {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
        }
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
        val proxyUse by vm.proxyUse.collectAsStateWithLifecycle()
        proxyUse?.notice?.let {
            Text(it, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
        if (!s.loading && s.error == null && s.stations.isEmpty()) {
            Text("No station matches.", modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(s.stations, key = { it.uuid }) { st ->
                val fav = Favorite.Web(st)
                val playing = now?.station == st.name
                ListItem(
                    headlineContent = { Text(st.name, fontWeight = if (playing) FontWeight.Bold else null) },
                    supportingContent = { Text(st.details, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingContent = { StationLogo(st.favicon, st.name, playing, s.logos) },
                    trailingContent = { Star(fav.key in keys) { vm.toggleFavorite(fav) } },
                    modifier = Modifier.clickable { vm.playWeb(st) },
                )
            }
        }
    }
}

@Composable
private fun SdrTab(vm: RadioController, mode: SdrMode) {
    val s by vm.sdr.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val freq = s.frequency(mode)
    val active = s.activeMode == mode
    // The dial covers the broadcast band.
    val (bandMin, bandMax, bandStep) = dialBand(mode)
    // The buttons and the seek follow the frequency: on shortwave they stay on shortwave.
    val more = mode == SdrMode.AM && s.moreBands
    val band = Band.of(freq)
    val (min, max, step) = if (more) {
        // The seek stays in the band, on the grid of the step.
        Triple((band.minHz + s.stepHz - 1) / s.stepHz * s.stepHz, band.maxHz / s.stepHz * s.stepHz, s.stepHz)
    } else {
        tuningBand(mode, freq)
    }
    // − and + cross from a band to the next on "More bands".
    val lowest = if (more) BANDS_MIN_HZ else min
    val highest = if (more) BANDS_MAX_HZ else max
    // About a minute and a half of seeking on "More bands", then it stops where it is.
    val seekLimit = if (more) 600 else Int.MAX_VALUE
    val canSeek = active && !s.seeking && (!more || s.stepHz >= 1_000)
    val dial = if (more) band.dial else Triple(bandMin, bandMax, bandStep)
    val rds = s.rdsInfo.takeIf { active && mode == SdrMode.FM }
    // A favourite takes the station's name when RDS gives one.
    val here = if (more) {
        Favorite.Tuned(mode, freq, formatFrequency(mode, freq) + if (s.demod == Demod.AM) "" else " ${s.demod.label}", s.demod)
    } else {
        Favorite.Tuned(mode, freq, rds?.name ?: formatFrequency(mode, freq))
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        FavoritesButton(
            // Plain AM lists its medium-wave stations; those of "More bands" wait there.
            favorites.filterIsInstance<Favorite.Tuned>().filter {
                it.mode == mode && (mode == SdrMode.FM || more || (it.demod == Demod.AM && it.frequencyHz in bandMin..bandMax))
            },
            vm,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            // The tuner: big frequency, transport controls, dial.
            Card(
                Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            ) {
                Column(
                    Modifier.padding(20.dp).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            formatFrequency(mode, freq),
                            // "446.00625 MHz" is longer than a broadcast frequency.
                            style = if (more) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                        Star(favorites.any { it.key == here.key }) { vm.toggleFavorite(here) }
                    }
                    rds?.name?.let { Text(it, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold) }
                    rds?.category(Region.americas)?.let {
                        Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    rds?.text?.let { Text(it, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center) }
                    SdrStatus(s, mode, active)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalIconButton(
                            onClick = { vm.seek(mode, -1, min, max, step, seekLimit) },
                            enabled = canSeek,
                            shapes = IconButtonDefaults.shapes(),
                        ) { Icon(RadioIcons.Previous, contentDescription = "Previous station") }
                        FilledTonalIconButton(
                            onClick = { vm.tune(mode, (freq - step).coerceAtLeast(lowest)) },
                            shapes = IconButtonDefaults.shapes(),
                        ) { Icon(RadioIcons.Minus, contentDescription = "Frequency −") }
                        // Play/stop: a large toggle whose shape morphs (round when off, square-ish when on).
                        FilledIconToggleButton(
                            checked = active,
                            onCheckedChange = { if (active) vm.stopSdr() else vm.requestSdr(mode) },
                            shapes = IconButtonDefaults.toggleableShapes(),
                            // Primary when off too: it is the main action of the tab.
                            colors = IconButtonDefaults.filledIconToggleButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                                checkedContainerColor = MaterialTheme.colorScheme.tertiary,
                                checkedContentColor = MaterialTheme.colorScheme.onTertiary,
                            ),
                            modifier = Modifier.size(IconButtonDefaults.largeContainerSize()),
                        ) {
                            if (active && s.connecting) {
                                LoadingIndicator(Modifier.size(IconButtonDefaults.largeIconSize), color = MaterialTheme.colorScheme.onTertiary)
                            } else {
                                Icon(
                                    if (active) RadioIcons.Stop else RadioIcons.Play,
                                    contentDescription = if (active) "Stop" else "Listen",
                                    modifier = Modifier.size(IconButtonDefaults.largeIconSize),
                                )
                            }
                        }
                        FilledTonalIconButton(
                            onClick = { vm.tune(mode, (freq + step).coerceAtMost(highest)) },
                            shapes = IconButtonDefaults.shapes(),
                        ) { Icon(RadioIcons.Plus, contentDescription = "Frequency +") }
                        FilledTonalIconButton(
                            onClick = { vm.seek(mode, 1, min, max, step, seekLimit) },
                            enabled = canSeek,
                            shapes = IconButtonDefaults.shapes(),
                        ) { Icon(RadioIcons.Next, contentDescription = "Next station") }
                    }
                    // The broadcast bands have a dial; VHF and UHF are far too wide for one.
                    dial?.let { (dialMin, dialMax, dialStep) ->
                        Slider(
                            value = freq.coerceIn(dialMin, dialMax).toFloat(),
                            onValueChange = { v -> vm.tune(mode, dialMin + ((v - dialMin) / dialStep).roundToLong() * dialStep) },
                            valueRange = dialMin.toFloat()..dialMax.toFloat(),
                        )
                    }
                    if (s.seeking) LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            if (more) {
                SectionCard("Band") {
                    ChoiceGroup(Band.entries, band, { it.label }, vm::selectBand)
                    FrequencyEntry(freq, vm::tuneBands)
                }
                SectionCard("Mode") {
                    ChoiceGroup(Demod.entries, s.demod, { it.label }, vm::setDemod)
                    Text(
                        when (s.demod) {
                            Demod.AM -> "AM: broadcast on long, medium and short wave, and aviation (108 to 137 MHz)."
                            Demod.NFM -> "Narrow FM: walkie-talkies (PMR446), radio amateurs' repeaters, marine VHF."
                            Demod.USB -> "Upper sideband: radio amateurs above 10 MHz, utility stations. Tune in small steps until the voice sounds natural."
                            Demod.LSB -> "Lower sideband: radio amateurs under 10 MHz. Tune in small steps until the voice sounds natural."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (s.demod == Demod.AM) {
                        Text("Bandwidth", style = MaterialTheme.typography.titleSmall)
                        ChoiceGroup(AmBandwidth.entries, s.amBandwidth, { "${(it.hz / 1000).toInt()} kHz" }, vm::setAmBandwidth)
                        Text(
                            "Narrow: less noise and fewer neighbouring stations. Wide: better sound when the signal is strong.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    // Four buttons in a row: above 30 MHz the unit goes in the title.
                    val inKhz = freq >= 30_000_000
                    Text(if (inKhz) "Step, in kHz" else "Step", style = MaterialTheme.typography.titleSmall)
                    ChoiceGroup(stepChoices(freq), s.stepHz, { if (inKhz) formatStep(it).removeSuffix(" kHz").replace("100 Hz", "0.1") else formatStep(it) }, vm::setStep)
                }
            }
            if (mode == SdrMode.FM) FmStations(s, favorites, vm)
            if (mode == SdrMode.FM) BuiltInFmCard()
            // The squelch is for FM and "More bands": plain AM stays plain.
            GainCard(s, vm, mode.takeIf { mode == SdrMode.FM || more })
            if (more) {
                Text(
                    "Under 24 MHz, connect a long wire (5 to 20 m) to the antenna input, away from chargers and routers. " +
                        "Long wave is at the edge of what the key receives. Digital and encrypted transmissions cannot be listened to.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/** The stations of the band: a scan fills the list, a tap tunes. */
@Composable
private fun FmStations(s: SdrState, favorites: List<Favorite>, vm: RadioController) {
    val scanning = s.scanProgress != null
    SectionCard("Stations") {
        Button(onClick = { if (scanning) vm.stopFmScan() else vm.scanFm() }) {
            Icon(if (scanning) RadioIcons.Stop else RadioIcons.Search, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (scanning) "Stop scanning" else "Scan the band")
        }
        s.scanProgress?.let { progress ->
            Text(progress, style = MaterialTheme.typography.bodyMedium)
            LinearWavyProgressIndicator(progress = { s.scanFraction }, modifier = Modifier.fillMaxWidth())
        }
        if (s.fmStations.isEmpty() && !scanning) {
            Text(
                "A scan listens to the whole band (under a minute, in silence) and lists the stations it finds.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        for (st in s.fmStations) {
            val frequency = formatFrequency(SdrMode.FM, st.hz)
            val fav = Favorite.Tuned(SdrMode.FM, st.hz, st.name ?: frequency)
            val playing = s.activeMode == SdrMode.FM && s.fmHz == st.hz && !scanning
            ListItem(
                headlineContent = { Text(st.name ?: frequency, fontWeight = if (playing) FontWeight.Bold else null) },
                supportingContent = { if (st.name != null) Text(frequency) },
                leadingContent = { StationBadge(st.name ?: "FM", playing) },
                trailingContent = { Star(favorites.any { it.key == fav.key }) { vm.toggleFavorite(fav) } },
                colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                modifier = Modifier.clickable { vm.playTuned(SdrMode.FM, st.hz) },
            )
        }
    }
}

@Composable
private fun SdrStatus(s: SdrState, mode: SdrMode, active: Boolean) {
    val text = when {
        !active -> "Stopped"
        s.connecting -> "Connecting to the key…"
        else -> listOfNotNull(
            s.tuner,
            s.signalDb?.let { "%.0f dBFS".format(it) },
            if (mode == SdrMode.FM) (if (s.stereo) "stereo" else "mono") else null,
            if (s.seeking) "seeking…" else null,
        ).joinToString(" · ")
    }
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Opens the phone's own FM app, on phones that have a tuner (headphones as antenna). */
@Composable
private fun BuiltInFmCard() {
    val context = LocalContext.current
    val app = remember { BuiltInFm.find(context) } ?: return
    SectionCard("Phone's FM tuner") {
        Text(
            "This phone has its own FM radio (wired headphones as the antenna). Android gives no way " +
                "to drive it from here: it opens in its own app.",
            style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = { runCatching { context.startActivity(app.launch) } }) { Text("Open \"${app.label}\"") }
    }
}

/** Any frequency of "More bands", typed in kHz or in MHz; [current] decides which is offered first. */
@Composable
private fun FrequencyEntry(current: Long, onTune: (Long) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var mhz by rememberSaveable(current >= 30_000_000) { mutableStateOf(current >= 30_000_000) }
    // To the nearest 10 Hz, the finest step.
    val hz = text.toDoubleOrNull()
        ?.let { (it * (if (mhz) 1e5 else 1e2)).roundToLong() * 10 }
        ?.takeIf { it in BANDS_MIN_HZ..BANDS_MAX_HZ }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = text,
            onValueChange = { typed ->
                val clean = typed.replace(',', '.').filter { it.isDigit() || it == '.' }
                text = (if (clean.count { it == '.' } > 1) text else clean).take(10)
            },
            label = { Text("Frequency") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { hz?.let(onTune) }),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = { mhz = !mhz }) { Text(if (mhz) "MHz" else "kHz") }
        Spacer(Modifier.width(8.dp))
        Button(onClick = { hz?.let(onTune) }, enabled = hz != null) { Text("Tune") }
    }
}

@Composable
private fun SourceSettings(s: SdrState, vm: RadioController) {
    run {
        ChoiceGroup(
            SdrSource.entries,
            s.source,
            {
                when (it) {
                    SdrSource.LOCAL -> "USB key"
                    SdrSource.DRIVER -> "Driver app"
                    SdrSource.NETWORK -> "Network"
                }
            },
            vm::setSource,
        )
        Text(
            when (s.source) {
                SdrSource.LOCAL -> "Key plugged into this phone, driven by the app itself."
                SdrSource.DRIVER -> "Key plugged into this phone, through the \"RTL-SDR driver\" app: to try if \"USB key\" fails."
                SdrSource.NETWORK -> "rtl_tcp server on a PC or a Raspberry Pi."
            },
            style = MaterialTheme.typography.bodySmall,
        )
        if (s.source == SdrSource.NETWORK) {
            Row {
                OutlinedTextField(
                    value = s.host, onValueChange = vm::setHost, label = { Text("Address") },
                    singleLine = true, modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(
                    value = s.port, onValueChange = vm::setPort, label = { Text("Port") },
                    singleLine = true, modifier = Modifier.width(100.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
        }
        SwitchRow("Antenna power (Bias-T)", "Only for an active antenna", s.biasTee, vm::setBiasTee)
    }
}

@Composable
internal fun SwitchRow(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        // Expressive switch: a check or a cross in the thumb, as on Android 16.
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            thumbContent = {
                Icon(
                    if (checked) RadioIcons.Check else RadioIcons.Close,
                    contentDescription = null,
                    modifier = Modifier.size(SwitchDefaults.IconSize),
                )
            },
        )
    }
}

/** Left end of the squelch slider, which reads "off". */
private const val SQUELCH_MIN_DB = -80f

@Composable
private fun GainCard(s: SdrState, vm: RadioController, mode: SdrMode? = null) {
    SectionCard("Reception") {
        SwitchRow("Automatic gain", null, s.autoGain, vm::setAutoGain)
        AnimatedVisibility(!s.autoGain) {
            Column {
                Text("Gain: %.0f dB".format(s.gainDb))
                Slider(value = s.gainDb, onValueChange = vm::setGainDb, valueRange = 0f..49.6f)
            }
        }
        if (mode != null) {
            val squelch = s.squelch(mode)
            val level = s.signalDb?.takeIf { s.activeMode == mode }
            Column {
                Text(if (squelch == null) "Squelch: off" else "Squelch: %.0f dBFS".format(squelch))
                Slider(
                    value = squelch ?: SQUELCH_MIN_DB,
                    onValueChange = { vm.setSquelch(mode, it.roundToInt().toFloat().takeIf { v -> v > SQUELCH_MIN_DB }) },
                    valueRange = SQUELCH_MIN_DB..0f,
                )
                Text(
                    "Mutes the sound while the signal is under this level: no hiss between two stations." +
                        (level?.let { " Now: %.0f dBFS".format(it) + if (squelch != null && it < squelch) ", muted." else "." } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** The way back to a freshly installed app, behind a question. */
@Composable
private fun ResetEverything(vm: RadioController) {
    var ask by rememberSaveable { mutableStateOf(false) }
    var keep by rememberSaveable { mutableStateOf(true) }
    OutlinedButton(onClick = { ask = true }) { Text("Reset everything…") }
    Text(
        "Puts every setting back to how it was when the app was installed.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (ask) {
        AlertDialog(
            onDismissRequest = { ask = false },
            title = { Text("Reset everything?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "The settings of the key, the proxies, the alarm, every option, the recent stations and the cache " +
                            "are erased. What is playing stops and the app starts again.",
                    )
                    Row(
                        Modifier.fillMaxWidth().clickable { keep = !keep },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = keep, onCheckedChange = { keep = it })
                        Text("Keep my favourites and the stations found by the scans")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.resetEverything(keep) }) { Text("Reset", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { ask = false }) { Text("Cancel") } },
        )
    }
}

/**
 * What is set once: the key, the web side, the broadcast options, the alarm, the proxies, "More bands".
 * Six groups, one open at a time; closed, the page fits on a screen.
 */
@Composable
private fun SettingsTab(vm: RadioController) {
    val s by vm.sdr.collectAsStateWithLifecycle()
    val web by vm.web.collectAsStateWithLifecycle()
    val dab by vm.dabState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { vm.refreshCacheSize() }

    @Composable
    fun Group(title: String, summary: String, content: @Composable () -> Unit) =
        SettingsGroup(title, summary, open == title, { open = if (open == title) null else title }, content)

    fun onOff(on: Boolean) = if (on) "on" else "off"

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Group(
            "RTL-SDR key",
            when (s.source) {
                SdrSource.LOCAL -> "USB key on this phone"
                SdrSource.DRIVER -> "Through the driver app"
                SdrSource.NETWORK -> "Network · ${s.host}:${s.port}"
            } + (if (s.biasTee) " · Bias-T" else "") + (if (s.ppm != 0) String.format(Locale.US, " · %+d ppm", s.ppm) else ""),
        ) {
            SourceSettings(s, vm)
            SwitchRow("Direct sampling", "For AM and shortwave on a V3 key; not needed on V4/V4L", s.directSampling, vm::setDirectSampling)
            Text(String.format(Locale.US, "Frequency correction: %+d ppm", s.ppm))
            Slider(
                value = s.ppm.toFloat(),
                onValueChange = { vm.setPpm(it.roundToInt()) },
                valueRange = -100f..100f,
            )
            Text(
                "For a key that receives a little off frequency. Leave 0 for an RTL-SDR Blog V3 or V4, " +
                    "whose crystal is accurate.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Group("Webradio", "Logos ${onOff(web.logos)} · recent ${onOff(web.recent)} · cache ${formatSize(web.cacheBytes)}") {
            SwitchRow("Station logos", "Fetched from each station's own website", web.logos, vm::setLogos)
            SwitchRow("Recent stations", "Keeps the last $RECENT_STATIONS stations listened to, on this phone", web.recent, vm::setRecent)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Cache")
                    Text(
                        "Logos and station lists kept on the phone: ${formatSize(web.cacheBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = vm::clearCache, enabled = web.cacheBytes > 0) { Text("Clear") }
            }
        }
        Group("DAB+, FM and AM", "Slideshow ${onOff(dab.slideshow)} · RDS ${onOff(s.rds)} · region ${s.region.label}") {
            Text("DAB+", style = MaterialTheme.typography.titleSmall)
            SwitchRow("Slideshow", "Pictures sent by the station: cover, logo, programme", dab.slideshow, vm::setSlideshow)
            SwitchRow(
                "Dynamic range compression",
                "Evens out loud and quiet passages, when the station sends the data; off for the full dynamics",
                dab.drc,
                vm::setDabDrc,
            )
            SwitchRow("Reception details", "The line of figures under the station: channel, signal, quality", dab.details, vm::setDabDetails)
            Text("FM", style = MaterialTheme.typography.titleSmall)
            SwitchRow("RDS", "Station name, category and text, when the station sends them", s.rds, vm::setRds)
            SwitchRow("Mono", "Less hiss on a weak station, at the cost of stereo", s.fmMono, vm::setFmMono)
            Text("Search stops on", style = MaterialTheme.typography.titleSmall)
            ChoiceGroup(SeekSensitivity.entries, s.seek, { it.label }, vm::setSeekSensitivity)
            Text(
                "For the seek buttons in FM and AM and for the FM scan: every station that stands out a little, or only the strong ones.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("Region", style = MaterialTheme.typography.titleSmall)
            ChoiceGroup(RegionChoice.entries, s.region, { it.label }, vm::setRegion)
            Text(
                "Medium-wave steps and FM de-emphasis: 9 kHz and 50 µs, or 10 kHz and 75 µs in the Americas. " +
                    "Auto follows the phone's country.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Group("Alarm", alarmSummary(vm)) { AlarmSettings(vm) }
        Group(
            "Proxy",
            if (web.proxy.type == ProxyType.NONE) {
                "None"
            } else {
                val count = web.proxy.routes().count { it.type() != java.net.Proxy.Type.DIRECT }
                "${web.proxy.type.label} first · $count set" + if (web.proxy.direct) " · then without" else ""
            },
        ) {
            ChoiceGroup(ProxyType.entries, web.proxy.type, { it.label }, vm::setProxyType)
            ProxyLists(web.proxy, vm)
            Text(
                "For the station directory, the streams and the logos. The RTL-SDR key is always reached directly. " +
                    "No user name or password. When a proxy does not answer, the next one is tried.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Group("Advanced", if (s.moreBands) "More bands on" else "More bands off") {
            SwitchRow(
                "More bands and modes",
                "The AM tab becomes \"More bands\": long, medium and short wave, VHF and UHF, in AM, narrow FM and single sideband (USB, LSB)",
                s.moreBands,
                vm::setMoreBands,
            )
            Text(
                "Off, the AM tab is plain medium-wave radio. Stations kept on \"More bands\" stay in its favourites.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ResetEverything(vm)
        }
        Text(
            "Radio $version · GPL-3.0-or-later\ngithub.com/UsernameAlreadyTakenSHT/Radio",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun DabTab(vm: RadioController) {
    val d by vm.dabState.collectAsStateWithLifecycle()
    val s by vm.sdr.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val keys = favorites.map { it.key }.toSet()
    val byEnsemble = d.stations.groupBy { "${it.ensemble} · channel ${it.channel}" }

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FavoritesButton(favorites.filterIsInstance<Favorite.Dab>(), vm, modifier = Modifier.padding(horizontal = 16.dp))
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = { if (d.scanning) vm.stopDab() else vm.scanDab() },
                            shapes = androidx.compose.material3.ButtonDefaults.shapes(),
                        ) {
                            Icon(if (d.scanning) RadioIcons.Stop else RadioIcons.Search, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(if (d.scanning) "Stop scanning" else "Scan for stations")
                        }
                        if (d.connecting) LoadingIndicator(Modifier.size(40.dp))
                    }
                    d.scanProgress?.let { progress ->
                        Text(progress, style = MaterialTheme.typography.bodyMedium)
                        val fraction = d.scanFraction
                        if (fraction != null) {
                            LinearWavyProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                    // Hidden by choice, it still comes back to say that the signal is gone.
                    if (d.details || d.status?.synced == false) DabStatusLine(d)
                    val picture = d.picture
                    if (picture != null && d.playing != null) {
                        val image = remember(picture) { picture.asImageBitmap() }
                        Image(
                            image,
                            contentDescription = "Picture sent by ${d.playing?.label}",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 260.dp)
                                .aspectRatio(image.width.toFloat() / image.height.coerceAtLeast(1), matchHeightConstraintsFirst = true)
                                .clip(RoundedCornerShape(12.dp)),
                        )
                    }
                    d.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (d.stations.isEmpty() && !d.scanning) {
                        Text(
                            "No station yet: start a scan (about 2 min, the key sweeps the 41 Band III channels). " +
                                "Vertical antenna, 35–40 cm elements, near a window.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
        for ((title, stations) in byEnsemble) {
            item(key = "h-$title") {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                )
            }
            items(stations, key = { "${it.channel}-${it.sid}" }) { st ->
                val fav = Favorite.Dab(st)
                val playing = d.playing?.let { it.sid == st.sid && it.channel == st.channel } == true
                ListItem(
                    headlineContent = {
                        Text(st.label, fontWeight = if (playing) FontWeight.Bold else FontWeight.Normal)
                    },
                    supportingContent = {
                        // The station on air shows what it says it plays.
                        val onAir = d.status?.text.takeIf { playing }
                        if (onAir != null) Text(onAir) else if (st.bitrateKbps > 0) Text("${st.bitrateKbps} kb/s")
                    },
                    leadingContent = { StationBadge(st.label, playing) },
                    trailingContent = { Star(fav.key in keys) { vm.toggleFavorite(fav) } },
                    modifier = Modifier.clickable { vm.playDab(st) },
                )
            }
        }
        item {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                GainCard(s, vm)
            }
        }
    }
}

@Composable
private fun DabStatusLine(d: DabState) {
    val st = d.status ?: return
    val parts = listOfNotNull(
        "Channel ${st.channel}",
        if (st.synced) "synced" else "no signal",
        if (st.synced) "SNR %.0f dB".format(st.snrDb) else null,
        if (st.synced) "FIC ${st.ficQuality} %" else null,
        st.ensemble?.label,
        st.audio,
        st.audioQuality?.let { "audio $it %" },
    )
    Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
