package app.ratatoskr.ui

import app.ratatoskr.resources.Res
import app.ratatoskr.resources.about_bt
import app.ratatoskr.resources.about_cable
import app.ratatoskr.resources.acceleration
import app.ratatoskr.resources.acceleration_note
import app.ratatoskr.resources.back
import app.ratatoskr.resources.bottom
import app.ratatoskr.resources.buttons_position
import app.ratatoskr.resources.cable_and_wifi
import app.ratatoskr.resources.connection_events
import app.ratatoskr.resources.dead_zone
import app.ratatoskr.resources.diagnostics
import app.ratatoskr.resources.dim_screen
import app.ratatoskr.resources.drag
import app.ratatoskr.resources.font
import app.ratatoskr.resources.inertia
import app.ratatoskr.resources.left_click
import app.ratatoskr.resources.natural_horizontal
import app.ratatoskr.resources.natural_vertical
import app.ratatoskr.resources.no_amplitude
import app.ratatoskr.resources.profile
import app.ratatoskr.resources.profile_note
import app.ratatoskr.resources.reports_per_second
import app.ratatoskr.resources.restore_default
import app.ratatoskr.resources.restore_defaults
import app.ratatoskr.resources.right_click
import app.ratatoskr.resources.screen_buttons
import app.ratatoskr.resources.section_about
import app.ratatoskr.resources.section_advanced
import app.ratatoskr.resources.section_gestures
import app.ratatoskr.resources.section_pointer
import app.ratatoskr.resources.section_screen
import app.ratatoskr.resources.section_scroll
import app.ratatoskr.resources.section_vibration
import app.ratatoskr.resources.sending
import app.ratatoskr.resources.settings
import app.ratatoskr.resources.show_touches
import app.ratatoskr.resources.source_code
import app.ratatoskr.resources.speed
import app.ratatoskr.resources.strength
import app.ratatoskr.resources.suggestion
import app.ratatoskr.resources.swipe_down
import app.ratatoskr.resources.swipe_left
import app.ratatoskr.resources.swipe_right
import app.ratatoskr.resources.swipe_up
import app.ratatoskr.resources.tap_always_on
import app.ratatoskr.resources.tap_slop
import app.ratatoskr.resources.tap_timeout
import app.ratatoskr.resources.tap_to_click
import app.ratatoskr.resources.test
import app.ratatoskr.resources.three_finger_gestures
import app.ratatoskr.resources.top
import app.ratatoskr.resources.touch
import app.ratatoskr.resources.trackpad
import app.ratatoskr.resources.version
import app.ratatoskr.resources.vibrate_on
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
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
import app.ratatoskr.core.gesture.SwipeDirection
import app.ratatoskr.core.shortcuts.Profile
import app.ratatoskr.core.shortcuts.ShortcutPreset
import app.ratatoskr.core.shortcuts.ShortcutSuggestions
import app.ratatoskr.data.Settings
import app.ratatoskr.data.SettingsRepository
import app.ratatoskr.data.VibrationStrength
import kotlin.math.roundToInt

private enum class Section(val label: StringResource) {
    TRACKPAD(Res.string.trackpad), POINTER(Res.string.section_pointer), SCROLL(Res.string.section_scroll),
    GESTURES(Res.string.section_gestures), VIBRATION(Res.string.section_vibration), SCREEN(Res.string.section_screen),
    ADVANCED(Res.string.section_advanced), DIAGNOSTICS(Res.string.diagnostics), ABOUT(Res.string.section_about),
}

@Composable
fun SettingsScreen(
    s: Settings,
    repo: SettingsRepository,
    hasAmplitudeControl: Boolean,
    onTestVibration: (VibrationStrength) -> Unit,
    onDiagnostics: () -> Unit,
    onBack: () -> Unit,
    /** "0.3.1 (abc1234)" */
    appVersion: String,
) {
    var section by rememberSaveable { mutableStateOf(Section.TRACKPAD) }
    Row(Modifier.fillMaxSize().background(Palette.Pad).padding(horizontal = 20.dp, vertical = 16.dp)) {
        Column(Modifier.width(210.dp).fillMaxHeight().verticalScroll(rememberScrollState())) {
            Text(stringResource(Res.string.settings), style = Type.title, modifier = Modifier.padding(start = 8.dp, bottom = 12.dp))
            Section.entries.forEach { sec ->
                val on = sec == section
                Text(
                    stringResource(sec.label),
                    style = Type.label.copy(color = if (on) Palette.Olive else Palette.Text),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { if (sec == Section.DIAGNOSTICS) onDiagnostics() else section = sec }
                        .padding(horizontal = 8.dp, vertical = 11.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            FlatButton(stringResource(Res.string.back), onBack, Modifier.padding(start = 4.dp))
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
                Section.ABOUT -> AboutSection(appVersion)
                Section.DIAGNOSTICS -> Unit
            }
        }
    }
}

/** "1.50×" (vírgula em português, como o String.format fazia). */
private fun times(v: Float): String {
    val c = (v * 100).roundToInt()
    val sep = if (androidx.compose.ui.text.intl.Locale.current.language == "pt") ',' else '.'
    return "${c / 100}$sep${(c % 100).toString().padStart(2, '0')}×"
}
private fun percent(v: Float) = "${(v * 100).roundToInt()}%"

@Composable
private fun TrackpadSection(s: Settings, repo: SettingsRepository) {
    SectionTitle(stringResource(Res.string.trackpad))
    ToggleRow(stringResource(Res.string.screen_buttons), s.screenButtons, repo::setScreenButtons)
    ChoiceRow(
        stringResource(Res.string.buttons_position),
        listOf(false to stringResource(Res.string.bottom), true to stringResource(Res.string.top)),
        s.buttonsOnTop,
        repo::setButtonsOnTop,
        enabled = s.screenButtons,
    )
    ToggleRow(
        stringResource(Res.string.tap_to_click),
        s.tapToClick || !s.screenButtons,
        repo::setTapToClick,
        enabled = s.screenButtons,
        note = if (!s.screenButtons) stringResource(Res.string.tap_always_on) else null,
    )
    ToggleRow(stringResource(Res.string.show_touches), s.showTouches, repo::setShowTouches)
}

@Composable
private fun PointerSection(s: Settings, repo: SettingsRepository) {
    SectionTitle(stringResource(Res.string.section_pointer))
    SliderRow(stringResource(Res.string.speed), s.pointerSpeed, 0.25f..3f, ::times, repo::setPointerSpeed)
    SliderRow(stringResource(Res.string.acceleration), s.pointerAcceleration, 0f..1f, ::percent, repo::setPointerAcceleration)
    Note(stringResource(Res.string.acceleration_note))
}

@Composable
private fun ScrollSection(s: Settings, repo: SettingsRepository) {
    SectionTitle(stringResource(Res.string.section_scroll))
    SliderRow(stringResource(Res.string.speed), s.scrollSpeed, 0.25f..3f, ::times, repo::setScrollSpeed)
    ToggleRow(stringResource(Res.string.inertia), s.scrollInertia, repo::setScrollInertia)
    ToggleRow(stringResource(Res.string.natural_vertical), s.naturalVertical, repo::setNaturalVertical)
    ToggleRow(stringResource(Res.string.natural_horizontal), s.naturalHorizontal, repo::setNaturalHorizontal)
}

private val directionLabels = mapOf(
    SwipeDirection.UP to Res.string.swipe_up,
    SwipeDirection.DOWN to Res.string.swipe_down,
    SwipeDirection.LEFT to Res.string.swipe_left,
    SwipeDirection.RIGHT to Res.string.swipe_right,
)

@Composable
private fun GesturesSection(s: Settings, repo: SettingsRepository) {
    var profile by rememberSaveable { mutableStateOf(Profile.LINUX) }
    SectionTitle(stringResource(Res.string.three_finger_gestures))
    ChoiceRow(stringResource(Res.string.profile), Profile.entries.map { it to it.label }, profile, { profile = it })
    val map = s.shortcutsFor(profile)
    SwipeDirection.entries.forEach { dir ->
        DropdownRow(
            label = stringResource(directionLabels.getValue(dir)),
            current = map.getValue(dir),
            options = ShortcutPreset.entries,
            text = { it.label },
            onSelect = { repo.setShortcut(profile, dir, it) },
        )
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (profile == Profile.WINDOWS) {
            FlatButton(stringResource(Res.string.restore_default), { repo.setShortcuts(Profile.WINDOWS, ShortcutSuggestions.windows) })
        } else {
            FlatButton(stringResource(Res.string.suggestion, "KDE"), { repo.setShortcuts(Profile.LINUX, ShortcutSuggestions.kde) })
            FlatButton(stringResource(Res.string.suggestion, "GNOME"), { repo.setShortcuts(Profile.LINUX, ShortcutSuggestions.gnome) })
            FlatButton(stringResource(Res.string.suggestion, "Hyprland"), { repo.setShortcuts(Profile.LINUX, ShortcutSuggestions.hyprland) })
        }
    }
    Note(stringResource(Res.string.profile_note))
}

@Composable
private fun VibrationSection(
    s: Settings,
    repo: SettingsRepository,
    hasAmplitude: Boolean,
    onTest: (VibrationStrength) -> Unit,
) {
    SectionTitle(stringResource(Res.string.section_vibration))
    ToggleRow(stringResource(Res.string.section_vibration), s.vibration, repo::setVibration)
    ChoiceRow(
        stringResource(Res.string.strength),
        VibrationStrength.entries.map { it to stringResource(it.label) },
        s.vibrationStrength,
        repo::setVibrationStrength,
        enabled = s.vibration,
        trailing = { FlatButton(stringResource(Res.string.test), { onTest(s.vibrationStrength) }, enabled = s.vibration) },
    )
    if (!hasAmplitude) Note(stringResource(Res.string.no_amplitude))
    SectionTitle(stringResource(Res.string.vibrate_on))
    ToggleRow(stringResource(Res.string.left_click), s.vibrateLeftClick, repo::setVibrateLeftClick, enabled = s.vibration)
    ToggleRow(stringResource(Res.string.right_click), s.vibrateRightClick, repo::setVibrateRightClick, enabled = s.vibration)
    ToggleRow(stringResource(Res.string.drag), s.vibrateDrag, repo::setVibrateDrag, enabled = s.vibration)
    ToggleRow(stringResource(Res.string.three_finger_gestures), s.vibrateSwipe, repo::setVibrateSwipe, enabled = s.vibration)
    ToggleRow(stringResource(Res.string.connection_events), s.vibrateConnection, repo::setVibrateConnection, enabled = s.vibration)
}

@Composable
private fun ScreenSection(s: Settings, repo: SettingsRepository) {
    SectionTitle(stringResource(Res.string.section_screen))
    ToggleRow(stringResource(Res.string.dim_screen), s.dimScreen, repo::setDimScreen)
}

@Composable
private fun AdvancedSection(s: Settings, repo: SettingsRepository) {
    SectionTitle(stringResource(Res.string.touch))
    SliderRow(stringResource(Res.string.tap_slop), s.tapSlopDp, 4f..24f, { "${it.roundToInt()} dp" }, repo::setTapSlop)
    SliderRow(
        stringResource(Res.string.tap_timeout), s.tapTimeoutMs.toFloat(), 100f..350f,
        { "${it.roundToInt()} ms" }, { repo.setTapTimeout(it.roundToInt()) },
    )
    SliderRow(stringResource(Res.string.dead_zone), s.edgeDeadZoneDp, 0f..48f, { "${it.roundToInt()} dp" }, repo::setDeadZone)
    SectionTitle(stringResource(Res.string.sending))
    ChoiceRow(
        stringResource(Res.string.reports_per_second),
        listOf(60 to "60", 100 to "100", 125 to "125"),
        s.reportRateHz,
        repo::setReportRate,
    )
    Spacer(Modifier.height(12.dp))
    FlatButton(stringResource(Res.string.restore_defaults), repo::resetAdvanced)
}

@Composable
private fun AboutSection(appVersion: String) {
    SectionTitle(stringResource(Res.string.section_about))
    InfoRow(stringResource(Res.string.version), appVersion)
    InfoRow(stringResource(Res.string.font), "Inter, SIL Open Font License 1.1")
    InfoRow("Bluetooth", stringResource(Res.string.about_bt))
    InfoRow(stringResource(Res.string.cable_and_wifi), stringResource(Res.string.about_cable))
    InfoRow(stringResource(Res.string.source_code), "github.com/Vicente-PIlonetto/Ratatoskr")
}

@Composable
fun DiagnosticsScreen(state: app.ratatoskr.bt.HidState?, netState: app.ratatoskr.net.NetState, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Palette.Pad).padding(horizontal = 28.dp, vertical = 20.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.diagnostics), style = Type.title, modifier = Modifier.weight(1f))
            FlatButton(stringResource(Res.string.back), onBack)
        }
        Spacer(Modifier.height(12.dp))
        if (state != null) {
            Text(Diagnostics.verdict(state), style = Type.body.copy(color = Diagnostics.verdictColor(state)))
            Spacer(Modifier.height(12.dp))
            Diagnostics.rows(state).forEach { (k, v) -> InfoRow(k, v) }
            SectionTitle(stringResource(Res.string.cable_and_wifi))
        } else {
            Diagnostics.deviceRows().forEach { (k, v) -> InfoRow(k, v) }
            Spacer(Modifier.height(12.dp))
        }
        Diagnostics.netRows(netState).forEach { (k, v) -> InfoRow(k, v) }
    }
}
