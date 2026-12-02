package io.github.usernamealreadytakensht.radio.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.usernamealreadytakensht.radio.RadioController
import io.github.usernamealreadytakensht.radio.web.ProxyConfig
import io.github.usernamealreadytakensht.radio.web.ProxyType

/**
 * The proxies of each kind, in the order they are tried: those of the kind chosen, then the
 * other kind's as a backup, then whether to go without a proxy at all.
 */
@Composable
internal fun ProxyLists(proxy: ProxyConfig, vm: RadioController) {
    if (proxy.type == ProxyType.NONE) return
    val use by vm.proxyUse.collectAsStateWithLifecycle()
    for ((rank, kind) in proxy.kinds.withIndex()) {
        val servers = proxy.servers(kind)
        Text(
            if (rank == 0) "${kind.label} proxies, tried first" else "${kind.label} proxies, tried next",
            style = MaterialTheme.typography.labelLarge,
        )
        servers.forEachIndexed { index, server ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = server.host, onValueChange = { vm.setProxyHost(kind, index, it) },
                    label = { Text(if (index == 0) "Address" else "Address ${index + 1}") },
                    singleLine = true, modifier = Modifier.weight(1f),
                    isError = server.host.isBlank() && rank == 0 && index == 0,
                )
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(
                    value = server.port, onValueChange = { vm.setProxyPort(kind, index, it) }, label = { Text("Port") },
                    singleLine = true, modifier = Modifier.width(96.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = server.address() == null && server.host.isNotBlank(),
                )
                IconButton(onClick = { vm.removeProxy(kind, index) }) {
                    Icon(RadioIcons.Close, contentDescription = "Remove ${kind.label} proxy ${index + 1}")
                }
            }
        }
        if (servers.size < ProxyConfig.MAX) {
            TextButton(onClick = { vm.addProxy(kind) }) { Text(if (kind == ProxyType.HTTP) "Add an HTTP proxy" else "Add a SOCKS5 proxy") }
        }
    }
    SwitchRow(
        "Without a proxy as a last resort",
        if (proxy.direct) "When no proxy answers, connects directly and says so" else "When no proxy answers, nothing connects",
        proxy.direct,
        vm::setProxyDirect,
    )
    use?.let {
        Text(
            it.notice ?: "Connected through ${it.label}",
            style = MaterialTheme.typography.bodySmall,
            color = if (it.rank == 0 && !it.direct) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary,
        )
    }
}
