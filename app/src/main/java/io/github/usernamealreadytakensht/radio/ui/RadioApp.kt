package io.github.usernamealreadytakensht.radio.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.usernamealreadytakensht.radio.RadioViewModel
import io.github.usernamealreadytakensht.radio.SdrSource
import io.github.usernamealreadytakensht.radio.SdrState
import io.github.usernamealreadytakensht.radio.dab.DAB_CHANNELS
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
        // The webradio notification (play/stop from the lock screen) needs it.
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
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
                else -> DabTab()
            }
        }
    }
}

@Composable
private fun NowPlayingBar(vm: RadioViewModel) {
    val web by vm.nowPlaying.collectAsStateWithLifecycle()
    val sdr by vm.sdr.collectAsStateWithLifecycle()
    val mode = sdr.activeMode
    val text = when {
        mode != null -> "${mode.name} · ${formatFrequency(mode, sdr.frequency(mode))}" +
            if (sdr.connecting) " · connexion…" else ""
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
                TextButton(onClick = vm::stopAll) { Text("Arrêter") }
            }
        }
    }
}

@Composable
private fun WebTab(vm: RadioViewModel) {
    val s by vm.web.collectAsStateWithLifecycle()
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
                ListItem(
                    headlineContent = { Text(st.name) },
                    supportingContent = { Text(st.details) },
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
    val driver = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            vm.startSdr(mode, RtlSdrDriver.HOST, RtlSdrDriver.PORT)
        } else {
            vm.onSdrError(RtlSdrDriver.errorMessage(result.data))
        }
    }
    val start = {
        if (s.source == SdrSource.NETWORK) {
            vm.startNetwork(mode)
        } else {
            try {
                driver.launch(RtlSdrDriver.intent())
            } catch (_: ActivityNotFoundException) {
                vm.onSdrError("Installe l'appli « RTL-SDR driver » (${RtlSdrDriver.PACKAGE}), ou choisis un serveur rtl_tcp réseau.")
            }
        }
    }
    val freq = s.frequency(mode)
    val active = s.activeMode == mode

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            formatFrequency(mode, freq),
            style = MaterialTheme.typography.displayMedium,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        val (min, max, step) = if (mode == SdrMode.FM) Triple(FM_MIN, FM_MAX, FM_STEP) else Triple(MW_MIN, MW_MAX, MW_STEP)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.align(Alignment.CenterHorizontally)) {
            OutlinedButton(onClick = { vm.setFrequency(mode, (freq - step).coerceAtLeast(min)) }) { Text("−") }
            OutlinedButton(onClick = { vm.setFrequency(mode, (freq + step).coerceAtMost(max)) }) { Text("+") }
        }
        Slider(
            value = freq.coerceIn(min, max).toFloat(),
            onValueChange = { v -> vm.setFrequency(mode, min + ((v - min) / step).roundToLong() * step) },
            valueRange = min.toFloat()..max.toFloat(),
        )
        if (mode == SdrMode.AM) ShortwaveEntry { vm.setFrequency(SdrMode.AM, it) }

        Button(
            onClick = { if (active) vm.stopSdr() else start() },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                when {
                    active && s.connecting -> "Connexion… (arrêter)"
                    active -> "Arrêter"
                    else -> "Écouter"
                },
            )
        }
        if (active && !s.connecting) {
            Text("Tuner : ${s.tuner ?: "?"} · Signal : ${s.signalDb?.let { "%.0f dBFS".format(it) } ?: "…"}")
        }
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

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
private fun GainCard(s: SdrState, vm: RadioViewModel, mode: SdrMode) {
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
private fun DabTab() {
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Card(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(
                    "DAB+ : décodeur pas encore intégré. Prochaine étape : compiler le cœur de welle.io " +
                        "(ou dablin) avec le NDK et lui donner le flux I/Q de la clé, comme pour la FM. " +
                        "Ci-dessous, les canaux de la bande III qu'il balaiera.",
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
        items(DAB_CHANNELS, key = { it.name }) { ch ->
            ListItem(
                headlineContent = { Text("Canal ${ch.name}") },
                supportingContent = { Text(String.format(Locale.FRANCE, "%.3f MHz", ch.frequencyKhz / 1000.0)) },
            )
        }
    }
}
