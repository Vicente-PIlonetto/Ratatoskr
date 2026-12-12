package app.trackpad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.trackpad.bt.HidState
import app.trackpad.bt.Link
import app.trackpad.bt.PcDevice
import app.trackpad.bt.Support
import app.trackpad.core.shortcuts.Profile
import app.trackpad.data.Settings

@Composable
fun ConnectionScreen(
    state: HidState,
    settings: Settings,
    devices: List<PcDevice>,
    pairingHint: Boolean,
    onConnect: (String) -> Unit,
    onDisconnect: () -> Unit,
    onProfile: (String, Profile) -> Unit,
    onPair: () -> Unit,
    onOpenTrackpad: () -> Unit,
    onSettings: () -> Unit,
    onDiagnostics: () -> Unit,
    onRequestPermissions: () -> Unit,
    onEnableBluetooth: () -> Unit,
) {
    Row(Modifier.fillMaxSize().background(Palette.Pad).padding(horizontal = 28.dp, vertical = 20.dp)) {
        Column(Modifier.weight(1f).fillMaxSize()) {
            Text("Computadores", style = Type.title)
            Spacer(Modifier.height(6.dp))
            StatusLine(state, onRequestPermissions, onEnableBluetooth, onDiagnostics)
            if (pairingHint) Note("Visível por 2 minutos. Pareie pelo computador.")
            Spacer(Modifier.height(12.dp))
            val ready = state.permissionsGranted && state.bluetoothOn
            if (ready && devices.isEmpty()) {
                Text("Nenhum computador pareado. Toque em Parear novo computador.", style = Type.body)
            } else if (ready) {
                LazyColumn(Modifier.fillMaxWidth()) {
                    items(devices, key = { it.address }) { d ->
                        DeviceRow(
                            device = d,
                            state = state,
                            profile = settings.profileFor(d.address),
                            onConnect = { onConnect(d.address) },
                            onDisconnect = onDisconnect,
                            onProfile = { onProfile(d.address, it) },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.width(24.dp))
        Column(Modifier.width(240.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val connected = state.link == Link.CONNECTED
            FlatButton("Abrir trackpad", onOpenTrackpad, Modifier.fillMaxWidth(), enabled = connected, active = connected)
            FlatButton(
                "Parear novo computador", onPair, Modifier.fillMaxWidth(),
                enabled = state.permissionsGranted && state.bluetoothOn && state.registered,
            )
            FlatButton("Configurações", onSettings, Modifier.fillMaxWidth())
            FlatButton("Diagnóstico", onDiagnostics, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun StatusLine(state: HidState, onPermissions: () -> Unit, onEnableBt: () -> Unit, onDiagnostics: () -> Unit) {
    when {
        !state.permissionsGranted -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Permissão de Bluetooth negada.", style = Type.body, modifier = Modifier.padding(end = 16.dp))
            FlatButton("Permitir", onPermissions)
        }
        state.support == Support.NO_BLUETOOTH || state.support == Support.UNSUPPORTED -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Este celular não permite o modo mouse Bluetooth.", style = Type.body, modifier = Modifier.padding(end = 16.dp))
            FlatButton("Diagnóstico", onDiagnostics)
        }
        !state.bluetoothOn -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text("O Bluetooth está desligado.", style = Type.body, modifier = Modifier.padding(end = 16.dp))
            FlatButton("Ligar Bluetooth", onEnableBt)
        }
        state.message != null -> Text(state.message, style = Type.body)
        else -> Text(
            when (state.link) {
                Link.CONNECTED -> "Conectado a ${state.device?.name}"
                Link.CONNECTING -> "Conectando a ${state.device?.name}"
                Link.RECONNECTING -> "Conexão perdida. Tentando reconectar."
                Link.IDLE -> if (state.registered) "Desconectado" else "Preparando o Bluetooth"
            },
            style = Type.small,
        )
    }
}

@Composable
private fun DeviceRow(
    device: PcDevice,
    state: HidState,
    profile: Profile,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onProfile: (Profile) -> Unit,
) {
    val isThis = state.device?.address == device.address
    val link = if (isThis) state.link else Link.IDLE
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(device.name, style = Type.body)
                Text(
                    when (link) {
                        Link.CONNECTED -> "Conectado"
                        Link.CONNECTING -> "Conectando"
                        Link.RECONNECTING -> "Reconectando"
                        Link.IDLE -> device.address
                    },
                    style = Type.small.copy(color = if (link == Link.CONNECTED) Palette.Olive else Palette.TextDim),
                )
            }
            Segmented(Profile.entries.map { it to it.label }, profile, onProfile)
            Spacer(Modifier.width(12.dp))
            if (link == Link.IDLE) {
                FlatButton("Conectar", onConnect, Modifier.width(140.dp), enabled = state.registered)
            } else {
                FlatButton("Desconectar", onDisconnect, Modifier.width(140.dp))
            }
        }
        Spacer(Modifier.height(10.dp))
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(Palette.Outline))
    }
}
