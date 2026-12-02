package io.github.usernamealreadytakensht.radio.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.usernamealreadytakensht.radio.AmBandwidth
import io.github.usernamealreadytakensht.radio.BuiltInFm
import io.github.usernamealreadytakensht.radio.DabState
import io.github.usernamealreadytakensht.radio.Favorite
import io.github.usernamealreadytakensht.radio.RadioViewModel
import io.github.usernamealreadytakensht.radio.SdrSource
import io.github.usernamealreadytakensht.radio.SdrState
import io.github.usernamealreadytakensht.radio.sdr.RtlSdrDriver
import io.github.usernamealreadytakensht.radio.sdr.SdrMode
import java.util.Locale
import kotlin.math.roundToLong

private val TABS = listOf("Webradio", "FM", "AM", "DAB+")

private const val FM_MIN = 87_500_000L
private const val FM_MAX = 108_000_000L
private const val FM_STEP = 100_000L
private const val MW_MIN = 531_000L
private const val MW_MAX = 1_602_000L
private const val MW_STEP = 9_000L

fun formatFrequency(mode: SdrMode, hz: Long): String = when (mode) {
    SdrMode.FM -> String.format(Locale.FRANCE, "%.1f MHz", hz / 1e6)
    SdrMode.AM -> if (hz < 2_000_000) "${hz / 1000} kHz" else String.format(Locale.FRANCE, "%.3f MHz", hz / 1e6)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadioApp(vm: RadioViewModel = viewModel()) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val context = LocalContext.current
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        // Notifications: webradio controls, and the "listening" one for FM, AM and DAB+.
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // The driver app opens the USB key and serves it as rtl_tcp, for every source.
    val driver = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        vm.onDriverResult(if (result.resultCode == Activity.RESULT_OK) null else RtlSdrDriver.errorMessage(result.data))
    }
    val driverRequest by vm.driverRequest.collectAsStateWithLifecycle()
    LaunchedEffect(driverRequest) {
        if (driverRequest) {
            try {
                driver.launch(RtlSdrDriver.intent())
            } catch (_: ActivityNotFoundException) {
                vm.onDriverResult("Installe l'appli « RTL-SDR driver » (${RtlSdrDriver.PACKAGE}), ou choisis un serveur rtl_tcp réseau.")
            }
        }
    }

    Scaffold(bottomBar = { NowPlayingBar(vm) }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            PrimaryTabRow(selectedTabIndex = tab) {
                TABS.forEachIndexed { index, title ->
                    Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title) })
                }
            }
            when (tab) {
                0 -> WebTab(vm)
                1 -> SdrTab(vm, SdrMode.FM)
                2 -> SdrTab(vm, SdrMode.AM)
                else -> DabTab(vm)
            }
        }
    }
}

@Composable
private fun NowPlayingBar(vm: RadioViewModel) {
    val web by vm.nowPlaying.collectAsStateWithLifecycle()
    val sdr by vm.sdr.collectAsStateWithLifecycle()
    val dab by vm.dabState.collectAsStateWithLifecycle()
    val sleepAt by vm.sleepAt.collectAsStateWithLifecycle()
    val mode = sdr.activeMode
    val playingDab = dab.playing
    val text = when {
        mode != null -> "${mode.name} · ${formatFrequency(mode, sdr.frequency(mode))}" +
            (if (sdr.stereo) " · stéréo" else "") + (if (sdr.connecting) " · connexion…" else "")
        playingDab != null -> "DAB+ · ${playingDab.label}" + (if (dab.connecting) " · connexion…" else "")
        web != null -> web!!.let { np -> listOfNotNull(np.station, np.error ?: np.title).joinToString(" — ") }
        else -> null
    }
    if (text != null) {
        Surface(tonalElevation = 3.dp) {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text, Modifier.weight(1f), maxLines = 2)
                SleepTimerButton(sleepAt, vm::setSleepTimer)
                TextButton(onClick = vm::stopAll) { Text("Arrêter") }
            }
        }
    }
}

@Composable
private fun SleepTimerButton(sleepAt: Long?, onSet: (Int?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Text(
                if (sleepAt == null) {
                    "Veille"
                } else {
                    "Veille ${((sleepAt - SystemClock.elapsedRealtime()) / 60_000 + 1).coerceAtLeast(1)} min"
                },
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (m in listOf(15, 30, 45, 60, 90)) {
                DropdownMenuItem(text = { Text("Arrêt dans $m min") }, onClick = { onSet(m); open = false })
            }
            if (sleepAt != null) DropdownMenuItem(text = { Text("Désactiver") }, onClick = { onSet(null); open = false })
        }
    }
}

/** Favourites of one source, as chips; a tap plays. */
@Composable
private fun FavoritesRow(favorites: List<Favorite>, onPlay: (Favorite) -> Unit) {
    if (favorites.isEmpty()) return
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(favorites, key = { it.key }) { f ->
            AssistChip(onClick = { onPlay(f) }, label = { Text("★ ${f.name}") })
        }
    }
}

@Composable
private fun Star(on: Boolean, onToggle: () -> Unit) {
    TextButton(onClick = onToggle) {
        Text(if (on) "★" else "☆", style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun WebTab(vm: RadioViewModel) {
    val s by vm.web.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val keys = favorites.map { it.key }.toSet()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = s.query,
                onValueChange = vm::setQuery,
                label = { Text("Station") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.search() }),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = vm::search) { Text("Chercher") }
        }
        FavoritesRow(favorites.filterIsInstance<Favorite.Web>(), vm::playFavorite)
        Row(
            Modifier.clickable { vm.setFranceOnly(!s.franceOnly) }.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = s.franceOnly, onCheckedChange = vm::setFranceOnly)
            Text("France uniquement")
        }
        if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
        LazyColumn(Modifier.fillMaxSize()) {
            items(s.stations, key = { it.uuid }) { st ->
                val fav = Favorite.Web(st)
                ListItem(
                    headlineContent = { Text(st.name) },
                    supportingContent = { Text(st.details) },
                    trailingContent = { Star(fav.key in keys) { vm.toggleFavorite(fav) } },
                    modifier = Modifier.clickable { vm.playWeb(st) },
                )
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun SdrTab(vm: RadioViewModel, mode: SdrMode) {
    val s by vm.sdr.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val freq = s.frequency(mode)
    val active = s.activeMode == mode
    val (min, max, step) = if (mode == SdrMode.FM) Triple(FM_MIN, FM_MAX, FM_STEP) else Triple(MW_MIN, MW_MAX, MW_STEP)
    val here = Favorite.Tuned(mode, freq, formatFrequency(mode, freq))

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FavoritesRow(favorites.filterIsInstance<Favorite.Tuned>().filter { it.mode == mode }, vm::playFavorite)
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(formatFrequency(mode, freq), style = MaterialTheme.typography.displayMedium)
                Star(favorites.any { it.key == here.key }) { vm.toggleFavorite(here) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.align(Alignment.CenterHorizontally)) {
                OutlinedButton(onClick = { vm.seek(mode, -1, min, max, step) }, enabled = active && !s.seeking) { Text("⏮") }
                OutlinedButton(onClick = { vm.setFrequency(mode, (freq - step).coerceAtLeast(min)) }) { Text("−") }
                OutlinedButton(onClick = { vm.setFrequency(mode, (freq + step).coerceAtMost(max)) }) { Text("+") }
                OutlinedButton(onClick = { vm.seek(mode, 1, min, max, step) }, enabled = active && !s.seeking) { Text("⏭") }
            }
            Slider(
                value = freq.coerceIn(min, max).toFloat(),
                onValueChange = { v -> vm.setFrequency(mode, min + ((v - min) / step).roundToLong() * step) },
                valueRange = min.toFloat()..max.toFloat(),
            )
            if (mode == SdrMode.AM) ShortwaveEntry { vm.setFrequency(SdrMode.AM, it) }

            Button(onClick = { if (active) vm.stopSdr() else vm.requestSdr(mode) }, modifier = Modifier.fillMaxWidth()) {
                Text(
                    when {
                        active && s.connecting -> "Connexion… (arrêter)"
                        active -> "Arrêter"
                        else -> "Écouter"
                    },
                )
            }
            if (active && !s.connecting) {
                Text(
                    listOfNotNull(
                        "Tuner : ${s.tuner ?: "?"}",
                        "Signal : ${s.signalDb?.let { "%.0f dBFS".format(it) } ?: "…"}",
                        if (mode == SdrMode.FM) (if (s.stereo) "stéréo" else "mono") else null,
                        if (s.seeking) "recherche…" else null,
                    ).joinToString(" · "),
                )
            }
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            if (mode == SdrMode.AM) {
                Text("Largeur de bande", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (b in AmBandwidth.entries) {
                        FilterChip(
                            selected = s.amBandwidth == b,
                            onClick = { vm.setAmBandwidth(b) },
                            label = { Text("${b.label} (${(b.hz / 1000).toInt()} kHz)") },
                        )
                    }
                }
            }
            if (mode == SdrMode.FM) BuiltInFmCard()
            SourceCard(s, vm)
            GainCard(s, vm, mode)
            if (mode == SdrMode.AM) {
                Text(
                    "AM : branche un long fil (5 à 20 m) sur l'antenne, loin des chargeurs et box. " +
                        "Les radios françaises n'émettent plus en AM ; la nuit, on capte l'étranger.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/** Opens the phone's own FM app, on phones that have a tuner (headphones as antenna). */
@Composable
private fun BuiltInFmCard() {
    val context = LocalContext.current
    val app = remember { BuiltInFm.find(context) } ?: return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Tuner FM du téléphone", style = MaterialTheme.typography.titleMedium)
            Text(
                "Ce téléphone a sa propre radio FM (écouteurs branchés comme antenne). Android ne permet pas " +
                    "de la piloter d'ici : elle s'ouvre dans son appli.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(onClick = { runCatching { context.startActivity(app.launch) } }) { Text("Ouvrir « ${app.label} »") }
        }
    }
}

/** Any frequency from 500 kHz to 30 MHz: shortwave or a medium-wave channel off the 9 kHz grid. */
@Composable
private fun ShortwaveEntry(onTune: (Long) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val khz = text.toLongOrNull()?.takeIf { it in 500..30_000 }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it.filter(Char::isDigit).take(5) },
            label = { Text("Fréquence (kHz), ondes courtes comprises") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { khz?.let { onTune(it * 1000) } }),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Button(onClick = { khz?.let { onTune(it * 1000) } }, enabled = khz != null) { Text("Aller") }
    }
}

@Composable
private fun SourceCard(s: SdrState, vm: RadioViewModel) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Source", style = MaterialTheme.typography.titleMedium)
            SourceOption("Clé USB sur ce téléphone (appli RTL-SDR driver)", s.source == SdrSource.LOCAL) {
                vm.setSource(SdrSource.LOCAL)
            }
            SourceOption("Serveur rtl_tcp sur le réseau (PC…)", s.source == SdrSource.NETWORK) {
                vm.setSource(SdrSource.NETWORK)
            }
            if (s.source == SdrSource.NETWORK) {
                Row {
                    OutlinedTextField(
                        value = s.host, onValueChange = vm::setHost, label = { Text("Adresse") },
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Alimentation antenne (Bias-T)")
                    Text("Seulement pour une antenne active", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = s.biasTee, onCheckedChange = vm::setBiasTee)
            }
        }
    }
}

@Composable
private fun SourceOption(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, onClick = onSelect, role = Role.RadioButton),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

@Composable
private fun GainCard(s: SdrState, vm: RadioViewModel, mode: SdrMode?) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Gain automatique", Modifier.weight(1f))
                Switch(checked = s.autoGain, onCheckedChange = vm::setAutoGain)
            }
            if (!s.autoGain) {
                Text("Gain : %.0f dB".format(s.gainDb))
                Slider(value = s.gainDb, onValueChange = vm::setGainDb, valueRange = 0f..49.6f)
            }
            if (mode == SdrMode.AM) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Échantillonnage direct (clé V3 ; inutile sur V4/V4L)", Modifier.weight(1f))
                    Switch(checked = s.directSampling, onCheckedChange = vm::setDirectSampling)
                }
            }
        }
    }
}

@Composable
private fun DabTab(vm: RadioViewModel) {
    val d by vm.dabState.collectAsStateWithLifecycle()
    val s by vm.sdr.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val keys = favorites.map { it.key }.toSet()
    val byEnsemble = d.stations.groupBy { "${it.ensemble} · canal ${it.channel}" }

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FavoritesRow(favorites.filterIsInstance<Favorite.Dab>(), vm::playFavorite)
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { if (d.scanning) vm.stopDab() else vm.scanDab() }) {
                            Text(if (d.scanning) "Arrêter la recherche" else "Rechercher les stations")
                        }
                        if (d.playing != null) OutlinedButton(onClick = vm::stopDab) { Text("Arrêter") }
                    }
                    d.scanProgress?.let {
                        Text(it)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    DabStatusLine(d)
                    d.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (d.stations.isEmpty() && !d.scanning) {
                        Text(
                            "Aucune station : lance une recherche (environ 2 min, la clé balaie les 41 canaux de la bande III). " +
                                "Antenne verticale, brins de 35–40 cm, près d'une fenêtre.",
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
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
                )
            }
            items(stations, key = { "${it.channel}-${it.sid}" }) { st ->
                val fav = Favorite.Dab(st)
                val playing = d.playing?.let { it.sid == st.sid && it.channel == st.channel } == true
                ListItem(
                    headlineContent = {
                        Text(st.label, fontWeight = if (playing) FontWeight.Bold else FontWeight.Normal)
                    },
                    supportingContent = { Text(if (st.bitrateKbps > 0) "${st.bitrateKbps} kb/s" else "") },
                    trailingContent = { Star(fav.key in keys) { vm.toggleFavorite(fav) } },
                    modifier = Modifier.clickable { vm.playDab(st) },
                )
            }
        }
        item {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SourceCard(s, vm)
                GainCard(s, vm, null)
            }
        }
    }
}

@Composable
private fun DabStatusLine(d: DabState) {
    val st = d.status ?: return
    val parts = listOfNotNull(
        "Canal ${st.channel}",
        if (st.synced) "synchro" else "pas de signal",
        if (st.synced) "SNR %.0f dB".format(st.snrDb) else null,
        if (st.synced) "FIC ${st.ficQuality} %" else null,
        st.ensemble?.label,
        st.audio,
        st.audioQuality?.let { "audio $it %" },
    )
    Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
}
