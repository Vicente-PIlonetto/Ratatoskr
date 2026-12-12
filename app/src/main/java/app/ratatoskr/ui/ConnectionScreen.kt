package app.ratatoskr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.ratatoskr.bt.HidState
import app.ratatoskr.bt.Link
import app.ratatoskr.bt.Support
import app.ratatoskr.core.shortcuts.Profile
import app.ratatoskr.net.PairStage
import app.ratatoskr.net.PairingState

/** BLUETOOTH: só Bluetooth (sem o Ratatoskr no PC). RATATOSKR: cabo, Wi-Fi e talvez Bluetooth. */
enum class Transport { BLUETOOTH, RATATOSKR }

/** Uma linha da lista de computadores. */
data class ComputerItem(
    val key: String,
    val name: String,
    val transport: Transport,
    /** Caminhos disponíveis agora, ex.: "Cabo · Wi-Fi · Bluetooth". */
    val detail: String,
    val link: Link,
    /** Por onde está conectado, ex.: "cabo". */
    val via: String?,
    val paired: Boolean,
    val profile: Profile,
)

@Composable
fun ConnectionScreen(
    hidState: HidState,
    message: String?,
    items: List<ComputerItem>,
    activeLink: Link,
    pairingHint: Boolean,
    pairing: PairingState?,
    onConnect: (ComputerItem) -> Unit,
    onDisconnect: (ComputerItem) -> Unit,
    onPairWifi: (ComputerItem) -> Unit,
    onForget: (ComputerItem) -> Unit,
    onProfile: (ComputerItem, Profile) -> Unit,
    onPairBluetooth: () -> Unit,
    onAddAddress: (String) -> Unit,
    onConfirmPairing: () -> Unit,
    onCancelPairing: () -> Unit,
    onOpenTrackpad: () -> Unit,
    onSettings: () -> Unit,
    onDiagnostics: () -> Unit,
    onRequestPermissions: () -> Unit,
    onEnableBluetooth: () -> Unit,
) {
    var addressOpen by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxSize().background(Palette.Pad).padding(horizontal = 28.dp, vertical = 20.dp)) {
        Column(Modifier.weight(1f).fillMaxSize()) {
            Text("Computadores", style = Type.title)
            Spacer(Modifier.height(6.dp))
            if (message != null) Text(message, style = Type.body)
            BluetoothLine(hidState, onRequestPermissions, onEnableBluetooth)
            if (pairingHint) Note("Visível por 2 minutos. Pareie pelo computador.")
            Spacer(Modifier.height(8.dp))
            if (items.isEmpty()) {
                Text("Nenhum computador pareado. Toque em Parear novo computador.", style = Type.body)
                Note("Computadores com o Ratatoskr instalado aparecem aqui, pelo cabo ou pela rede.")
            } else {
                LazyColumn(Modifier.fillMaxWidth()) {
                    items(items, key = { it.key }) { item ->
                        ComputerRow(
                            item = item,
                            canConnectBluetooth = hidState.registered,
                            onConnect = { onConnect(item) },
                            onDisconnect = { onDisconnect(item) },
                            onPair = { onPairWifi(item) },
                            onForget = { onForget(item) },
                            onProfile = { onProfile(item, it) },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.width(24.dp))
        Column(Modifier.width(240.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val connected = activeLink == Link.CONNECTED
            FlatButton("Abrir trackpad", onOpenTrackpad, Modifier.fillMaxWidth(), enabled = connected, active = connected)
            FlatButton(
                "Parear novo computador", onPairBluetooth, Modifier.fillMaxWidth(),
                enabled = hidState.permissionsGranted && hidState.bluetoothOn && hidState.registered,
            )
            FlatButton("Adicionar por endereço", { addressOpen = true }, Modifier.fillMaxWidth())
            FlatButton("Configurações", onSettings, Modifier.fillMaxWidth())
            FlatButton("Diagnóstico", onDiagnostics, Modifier.fillMaxWidth())
        }
    }
    if (addressOpen) AddressDialog(onDismiss = { addressOpen = false }, onSubmit = { addressOpen = false; onAddAddress(it) })
    if (pairing != null) PairingDialog(pairing, onConfirmPairing, onCancelPairing)
}

@Composable
private fun BluetoothLine(state: HidState, onPermissions: () -> Unit, onEnableBt: () -> Unit) {
    val (text, action) = when {
        !state.permissionsGranted -> "Permissão de Bluetooth negada." to ("Permitir" to onPermissions)
        state.support == Support.NO_BLUETOOTH || state.support == Support.UNSUPPORTED ->
            "Este celular não permite o modo mouse Bluetooth. Use o cabo ou o Wi-Fi." to null
        !state.bluetoothOn -> "O Bluetooth está desligado." to ("Ligar Bluetooth" to onEnableBt)
        state.message != null -> state.message to null
        else -> return
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
        Text(text, style = Type.small, modifier = Modifier.padding(end = 16.dp))
        if (action != null) FlatButton(action.first, action.second)
    }
}

@Composable
private fun ComputerRow(
    item: ComputerItem,
    canConnectBluetooth: Boolean,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onPair: () -> Unit,
    onForget: () -> Unit,
    onProfile: (Profile) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.name, style = Type.body)
                val status = when (item.link) {
                    Link.CONNECTED -> if (item.via != null) "Conectado por ${item.via}" else "Conectado"
                    Link.CONNECTING -> "Conectando"
                    Link.RECONNECTING -> "Reconectando"
                    Link.IDLE -> item.detail
                }
                Text(status, style = Type.small.copy(color = if (item.link == Link.CONNECTED) Palette.Olive else Palette.TextDim))
            }
            if (item.paired) {
                Segmented(Profile.entries.map { it to it.label }, item.profile, onProfile)
                Spacer(Modifier.width(10.dp))
            }
            when {
                !item.paired -> FlatButton("Parear", onPair, Modifier.width(130.dp))
                item.link == Link.IDLE -> FlatButton(
                    "Conectar", onConnect, Modifier.width(130.dp),
                    enabled = item.transport == Transport.RATATOSKR || canConnectBluetooth,
                )
                else -> FlatButton("Desconectar", onDisconnect, Modifier.width(130.dp))
            }
            if (item.paired && item.transport == Transport.RATATOSKR && item.link == Link.IDLE) {
                Spacer(Modifier.width(8.dp))
                FlatButton("Esquecer", onForget)
            }
        }
        Spacer(Modifier.height(10.dp))
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(Palette.Outline))
    }
}

@Composable
private fun DialogPanel(content: @Composable () -> Unit) {
    Column(
        Modifier
            .width(460.dp)
            .background(Palette.Pad, RoundedCornerShape(12.dp))
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
private fun AddressDialog(onDismiss: () -> Unit, onSubmit: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss) {
        DialogPanel {
            Text("Adicionar por endereço", style = Type.title)
            Note("IP ou nome do computador, opcionalmente com a porta (padrão 47822).")
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                placeholder = { Text("192.168.0.10", style = Type.body.copy(color = Palette.TextFaint)) },
                textStyle = Type.body,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Palette.Olive,
                    unfocusedBorderColor = Palette.Line,
                    cursorColor = Palette.Olive,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FlatButton("Procurar", { onSubmit(text) }, enabled = text.isNotBlank(), active = text.isNotBlank())
                FlatButton("Cancelar", onDismiss)
            }
        }
    }
}

@Composable
private fun PairingDialog(p: PairingState, onConfirm: () -> Unit, onCancel: () -> Unit) {
    Dialog(onDismissRequest = onCancel) {
        DialogPanel {
            Text("Parear com ${p.name}", style = Type.title)
            when (p.stage) {
                PairStage.WAITING -> {
                    Text("Esperando o computador.", style = Type.body)
                    FlatButton("Cancelar", onCancel)
                }
                PairStage.CODE -> {
                    val code = p.code.orEmpty()
                    Text(
                        if (code.length == 6) "${code.take(3)} ${code.drop(3)}" else code,
                        style = Type.title.copy(fontSize = 34.sp, letterSpacing = 2.sp),
                    )
                    Text("Confira se o mesmo código aparece na tela do computador.", style = Type.body)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FlatButton("Os códigos são iguais", onConfirm, active = true)
                        FlatButton("Cancelar", onCancel)
                    }
                }
                PairStage.CONFIRMING -> {
                    Text("Confirme no computador.", style = Type.body)
                    FlatButton("Cancelar", onCancel)
                }
            }
        }
    }
}
