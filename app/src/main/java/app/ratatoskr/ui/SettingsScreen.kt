package app.ratatoskr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.ratatoskr.BuildConfig
import app.ratatoskr.core.gesture.SwipeDirection
import app.ratatoskr.core.shortcuts.Profile
import app.ratatoskr.core.shortcuts.ShortcutPreset
import app.ratatoskr.core.shortcuts.ShortcutSuggestions
import app.ratatoskr.data.Settings
import app.ratatoskr.data.SettingsRepository
import app.ratatoskr.data.VibrationStrength
import kotlin.math.roundToInt

private enum class Section(val label: String) {
    TRACKPAD("Trackpad"), POINTER("Ponteiro"), SCROLL("Rolagem"), GESTURES("Gestos"),
    VIBRATION("Vibração"), SCREEN("Tela"), ADVANCED("Avançado"), DIAGNOSTICS("Diagnóstico"), ABOUT("Sobre"),
}

@Composable
fun SettingsScreen(
    s: Settings,
    repo: SettingsRepository,
    hasAmplitudeControl: Boolean,
    onTestVibration: (VibrationStrength) -> Unit,
    onDiagnostics: () -> Unit,
    onBack: () -> Unit,
) {
    var section by rememberSaveable { mutableStateOf(Section.TRACKPAD) }
    Row(Modifier.fillMaxSize().background(Palette.Pad).padding(horizontal = 20.dp, vertical = 16.dp)) {
        Column(Modifier.width(210.dp).fillMaxHeight().verticalScroll(rememberScrollState())) {
            Text("Configurações", style = Type.title, modifier = Modifier.padding(start = 8.dp, bottom = 12.dp))
            Section.entries.forEach { sec ->
                val on = sec == section
                Text(
                    sec.label,
                    style = Type.label.copy(color = if (on) Palette.Olive else Palette.Text),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { if (sec == Section.DIAGNOSTICS) onDiagnostics() else section = sec }
                        .padding(horizontal = 8.dp, vertical = 11.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            FlatButton("Voltar", onBack, Modifier.padding(start = 4.dp))
        }
        Spacer(Modifier.width(24.dp).fillMaxHeight())
        Spacer(Modifier.width(1.dp).fillMaxHeight().background(Palette.Outline))
        Spacer(Modifier.width(24.dp))
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(end = 8.dp, bottom = 24.dp)) {
            when (section) {
                Section.TRACKPAD -> TrackpadSection(s, repo)
                Section.POINTER -> PointerSection(s, repo)
                Section.SCROLL -> ScrollSection(s, repo)
                Section.GESTURES -> GesturesSection(s, repo)
                Section.VIBRATION -> VibrationSection(s, repo, hasAmplitudeControl, onTestVibration)
                Section.SCREEN -> ScreenSection(s, repo)
                Section.ADVANCED -> AdvancedSection(s, repo)
                Section.ABOUT -> AboutSection()
                Section.DIAGNOSTICS -> Unit
            }
        }
    }
}

private fun times(v: Float) = "%.2f×".format(v).replace('.', ',')
private fun percent(v: Float) = "${(v * 100).roundToInt()}%"

@Composable
private fun TrackpadSection(s: Settings, repo: SettingsRepository) {
    SectionTitle("Trackpad")
    ToggleRow("Botões na tela", s.screenButtons, repo::setScreenButtons)
    ChoiceRow(
        "Posição dos botões",
        listOf(false to "Embaixo", true to "Em cima"),
        s.buttonsOnTop,
        repo::setButtonsOnTop,
        enabled = s.screenButtons,
    )
    ToggleRow(
        "Toque para clicar",
        s.tapToClick || !s.screenButtons,
        repo::setTapToClick,
        enabled = s.screenButtons,
        note = if (!s.screenButtons) "Sempre ligado sem botões na tela." else null,
    )
    ToggleRow("Mostrar toques", s.showTouches, repo::setShowTouches)
}

@Composable
private fun PointerSection(s: Settings, repo: SettingsRepository) {
    SectionTitle("Ponteiro")
    SliderRow("Velocidade", s.pointerSpeed, 0.25f..3f, ::times, repo::setPointerSpeed)
    SliderRow("Aceleração", s.pointerAcceleration, 0f..1f, ::percent, repo::setPointerAcceleration)
    Note("Com aceleração alta, movimentos lentos ficam mais precisos e rápidos atravessam a tela.")
}

@Composable
private fun ScrollSection(s: Settings, repo: SettingsRepository) {
    SectionTitle("Rolagem")
    SliderRow("Velocidade", s.scrollSpeed, 0.25f..3f, ::times, repo::setScrollSpeed)
    ToggleRow("Inércia ao soltar", s.scrollInertia, repo::setScrollInertia)
    ToggleRow("Rolagem natural vertical", s.naturalVertical, repo::setNaturalVertical)
    ToggleRow("Rolagem natural horizontal", s.naturalHorizontal, repo::setNaturalHorizontal)
}

private val directionLabels = mapOf(
    SwipeDirection.UP to "Três dedos para cima",
    SwipeDirection.DOWN to "Três dedos para baixo",
    SwipeDirection.LEFT to "Três dedos para a esquerda",
    SwipeDirection.RIGHT to "Três dedos para a direita",
)

@Composable
private fun GesturesSection(s: Settings, repo: SettingsRepository) {
    var profile by rememberSaveable { mutableStateOf(Profile.LINUX) }
    SectionTitle("Gestos de três dedos")
    ChoiceRow("Perfil", Profile.entries.map { it to it.label }, profile, { profile = it })
    val map = s.shortcutsFor(profile)
    SwipeDirection.entries.forEach { dir ->
        DropdownRow(
            label = directionLabels.getValue(dir),
            current = map.getValue(dir),
            options = ShortcutPreset.entries,
            text = { it.label },
            onSelect = { repo.setShortcut(profile, dir, it) },
        )
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (profile == Profile.WINDOWS) {
            FlatButton("Restaurar padrão", { repo.setShortcuts(Profile.WINDOWS, ShortcutSuggestions.windows) })
        } else {
            FlatButton("Sugestão KDE", { repo.setShortcuts(Profile.LINUX, ShortcutSuggestions.kde) })
            FlatButton("Sugestão GNOME", { repo.setShortcuts(Profile.LINUX, ShortcutSuggestions.gnome) })
            FlatButton("Sugestão Hyprland", { repo.setShortcuts(Profile.LINUX, ShortcutSuggestions.hyprland) })
        }
    }
    Note("O perfil de cada computador é escolhido na tela de conexão.")
}

@Composable
private fun VibrationSection(
    s: Settings,
    repo: SettingsRepository,
    hasAmplitude: Boolean,
    onTest: (VibrationStrength) -> Unit,
) {
    SectionTitle("Vibração")
    ToggleRow("Vibração", s.vibration, repo::setVibration)
    ChoiceRow(
        "Intensidade",
        VibrationStrength.entries.map { it to it.label },
        s.vibrationStrength,
        repo::setVibrationStrength,
        enabled = s.vibration,
        trailing = { FlatButton("Testar", { onTest(s.vibrationStrength) }, enabled = s.vibration) },
    )
    if (!hasAmplitude) Note("Este celular não controla a força da vibração; muda só a duração.")
    SectionTitle("Vibrar em")
    ToggleRow("Clique esquerdo", s.vibrateLeftClick, repo::setVibrateLeftClick, enabled = s.vibration)
    ToggleRow("Clique direito", s.vibrateRightClick, repo::setVibrateRightClick, enabled = s.vibration)
    ToggleRow("Início e fim do arrasto", s.vibrateDrag, repo::setVibrateDrag, enabled = s.vibration)
    ToggleRow("Gestos de três dedos", s.vibrateSwipe, repo::setVibrateSwipe, enabled = s.vibration)
    ToggleRow("Conexão e desconexão", s.vibrateConnection, repo::setVibrateConnection, enabled = s.vibration)
}

@Composable
private fun ScreenSection(s: Settings, repo: SettingsRepository) {
    SectionTitle("Tela")
    ToggleRow("Escurecer a tela durante o uso", s.dimScreen, repo::setDimScreen)
}

@Composable
private fun AdvancedSection(s: Settings, repo: SettingsRepository) {
    SectionTitle("Toque")
    SliderRow("Movimento máximo de um toque", s.tapSlopDp, 4f..24f, { "${it.roundToInt()} dp" }, repo::setTapSlop)
    SliderRow(
        "Duração máxima de um toque", s.tapTimeoutMs.toFloat(), 100f..350f,
        { "${it.roundToInt()} ms" }, { repo.setTapTimeout(it.roundToInt()) },
    )
    SliderRow("Zona morta nas bordas", s.edgeDeadZoneDp, 0f..48f, { "${it.roundToInt()} dp" }, repo::setDeadZone)
    SectionTitle("Envio")
    ChoiceRow(
        "Relatórios por segundo",
        listOf(60 to "60", 100 to "100", 125 to "125"),
        s.reportRateHz,
        repo::setReportRate,
    )
    Spacer(Modifier.height(12.dp))
    FlatButton("Restaurar padrões", repo::resetAdvanced)
}

@Composable
private fun AboutSection() {
    SectionTitle("Sobre")
    InfoRow("Versão", "${BuildConfig.VERSION_NAME} (${BuildConfig.GIT_COMMIT})")
    InfoRow("Fonte", "Inter, SIL Open Font License 1.1")
    InfoRow("Bluetooth", "Mouse Bluetooth (HID), sem programa no computador")
    InfoRow("Cabo e Wi-Fi", "Com o Ratatoskr instalado no computador (Linux)")
    InfoRow("Código", "github.com/Vicente-PIlonetto/Ratatoskr")
}

@Composable
fun DiagnosticsScreen(state: app.ratatoskr.bt.HidState, netState: app.ratatoskr.net.NetState, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Palette.Pad).padding(horizontal = 28.dp, vertical = 20.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Diagnóstico", style = Type.title, modifier = Modifier.weight(1f))
            FlatButton("Voltar", onBack)
        }
        Spacer(Modifier.height(12.dp))
        Text(Diagnostics.verdict(state), style = Type.body.copy(color = Diagnostics.verdictColor(state)))
        Spacer(Modifier.height(12.dp))
        Diagnostics.rows(state).forEach { (k, v) -> InfoRow(k, v) }
        SectionTitle("Cabo e Wi-Fi")
        Diagnostics.netRows(netState).forEach { (k, v) -> InfoRow(k, v) }
    }
}
