package app.ratatoskr.ui

import androidx.annotation.StringRes
import app.ratatoskr.R
import androidx.compose.ui.res.stringResource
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

private enum class Section(@StringRes val label: Int) {
    TRACKPAD(R.string.trackpad), POINTER(R.string.section_pointer), SCROLL(R.string.section_scroll),
    GESTURES(R.string.section_gestures), VIBRATION(R.string.section_vibration), SCREEN(R.string.section_screen),
    ADVANCED(R.string.section_advanced), DIAGNOSTICS(R.string.diagnostics), ABOUT(R.string.section_about),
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
            Text(stringResource(R.string.settings), style = Type.title, modifier = Modifier.padding(start = 8.dp, bottom = 12.dp))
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
            FlatButton(stringResource(R.string.back), onBack, Modifier.padding(start = 4.dp))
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

private fun times(v: Float) = "%.2f×".format(v)
private fun percent(v: Float) = "${(v * 100).roundToInt()}%"

@Composable
private fun TrackpadSection(s: Settings, repo: SettingsRepository) {
    SectionTitle(stringResource(R.string.trackpad))
    ToggleRow(stringResource(R.string.screen_buttons), s.screenButtons, repo::setScreenButtons)
    ChoiceRow(
        stringResource(R.string.buttons_position),
        listOf(false to stringResource(R.string.bottom), true to stringResource(R.string.top)),
        s.buttonsOnTop,
        repo::setButtonsOnTop,
        enabled = s.screenButtons,
    )
    ToggleRow(
        stringResource(R.string.tap_to_click),
        s.tapToClick || !s.screenButtons,
        repo::setTapToClick,
        enabled = s.screenButtons,
        note = if (!s.screenButtons) stringResource(R.string.tap_always_on) else null,
    )
    ToggleRow(stringResource(R.string.show_touches), s.showTouches, repo::setShowTouches)
}

@Composable
private fun PointerSection(s: Settings, repo: SettingsRepository) {
    SectionTitle(stringResource(R.string.section_pointer))
    SliderRow(stringResource(R.string.speed), s.pointerSpeed, 0.25f..3f, ::times, repo::setPointerSpeed)
    SliderRow(stringResource(R.string.acceleration), s.pointerAcceleration, 0f..1f, ::percent, repo::setPointerAcceleration)
    Note(stringResource(R.string.acceleration_note))
}

@Composable
private fun ScrollSection(s: Settings, repo: SettingsRepository) {
    SectionTitle(stringResource(R.string.section_scroll))
    SliderRow(stringResource(R.string.speed), s.scrollSpeed, 0.25f..3f, ::times, repo::setScrollSpeed)
    ToggleRow(stringResource(R.string.inertia), s.scrollInertia, repo::setScrollInertia)
    ToggleRow(stringResource(R.string.natural_vertical), s.naturalVertical, repo::setNaturalVertical)
    ToggleRow(stringResource(R.string.natural_horizontal), s.naturalHorizontal, repo::setNaturalHorizontal)
}

private val directionLabels = mapOf(
    SwipeDirection.UP to R.string.swipe_up,
    SwipeDirection.DOWN to R.string.swipe_down,
    SwipeDirection.LEFT to R.string.swipe_left,
    SwipeDirection.RIGHT to R.string.swipe_right,
)

@Composable
private fun GesturesSection(s: Settings, repo: SettingsRepository) {
    var profile by rememberSaveable { mutableStateOf(Profile.LINUX) }
    SectionTitle(stringResource(R.string.three_finger_gestures))
    ChoiceRow(stringResource(R.string.profile), Profile.entries.map { it to it.label }, profile, { profile = it })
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
            FlatButton(stringResource(R.string.restore_default), { repo.setShortcuts(Profile.WINDOWS, ShortcutSuggestions.windows) })
        } else {
            FlatButton(stringResource(R.string.suggestion, "KDE"), { repo.setShortcuts(Profile.LINUX, ShortcutSuggestions.kde) })
            FlatButton(stringResource(R.string.suggestion, "GNOME"), { repo.setShortcuts(Profile.LINUX, ShortcutSuggestions.gnome) })
            FlatButton(stringResource(R.string.suggestion, "Hyprland"), { repo.setShortcuts(Profile.LINUX, ShortcutSuggestions.hyprland) })
        }
    }
    Note(stringResource(R.string.profile_note))
}

@Composable
private fun VibrationSection(
    s: Settings,
    repo: SettingsRepository,
    hasAmplitude: Boolean,
    onTest: (VibrationStrength) -> Unit,
) {
    SectionTitle(stringResource(R.string.section_vibration))
    ToggleRow(stringResource(R.string.section_vibration), s.vibration, repo::setVibration)
    ChoiceRow(
        stringResource(R.string.strength),
        VibrationStrength.entries.map { it to stringResource(it.label) },
        s.vibrationStrength,
        repo::setVibrationStrength,
        enabled = s.vibration,
        trailing = { FlatButton(stringResource(R.string.test), { onTest(s.vibrationStrength) }, enabled = s.vibration) },
    )
    if (!hasAmplitude) Note(stringResource(R.string.no_amplitude))
    SectionTitle(stringResource(R.string.vibrate_on))
    ToggleRow(stringResource(R.string.left_click), s.vibrateLeftClick, repo::setVibrateLeftClick, enabled = s.vibration)
    ToggleRow(stringResource(R.string.right_click), s.vibrateRightClick, repo::setVibrateRightClick, enabled = s.vibration)
    ToggleRow(stringResource(R.string.drag), s.vibrateDrag, repo::setVibrateDrag, enabled = s.vibration)
    ToggleRow(stringResource(R.string.three_finger_gestures), s.vibrateSwipe, repo::setVibrateSwipe, enabled = s.vibration)
    ToggleRow(stringResource(R.string.connection_events), s.vibrateConnection, repo::setVibrateConnection, enabled = s.vibration)
}

@Composable
private fun ScreenSection(s: Settings, repo: SettingsRepository) {
    SectionTitle(stringResource(R.string.section_screen))
    ToggleRow(stringResource(R.string.dim_screen), s.dimScreen, repo::setDimScreen)
}

@Composable
private fun AdvancedSection(s: Settings, repo: SettingsRepository) {
    SectionTitle(stringResource(R.string.touch))
    SliderRow(stringResource(R.string.tap_slop), s.tapSlopDp, 4f..24f, { "${it.roundToInt()} dp" }, repo::setTapSlop)
    SliderRow(
        stringResource(R.string.tap_timeout), s.tapTimeoutMs.toFloat(), 100f..350f,
        { "${it.roundToInt()} ms" }, { repo.setTapTimeout(it.roundToInt()) },
    )
    SliderRow(stringResource(R.string.dead_zone), s.edgeDeadZoneDp, 0f..48f, { "${it.roundToInt()} dp" }, repo::setDeadZone)
    SectionTitle(stringResource(R.string.sending))
    ChoiceRow(
        stringResource(R.string.reports_per_second),
        listOf(60 to "60", 100 to "100", 125 to "125"),
        s.reportRateHz,
        repo::setReportRate,
    )
    Spacer(Modifier.height(12.dp))
    FlatButton(stringResource(R.string.restore_defaults), repo::resetAdvanced)
}

@Composable
private fun AboutSection() {
    SectionTitle(stringResource(R.string.section_about))
    InfoRow(stringResource(R.string.version), "${BuildConfig.VERSION_NAME} (${BuildConfig.GIT_COMMIT})")
    InfoRow(stringResource(R.string.font), "Inter, SIL Open Font License 1.1")
    InfoRow("Bluetooth", stringResource(R.string.about_bt))
    InfoRow(stringResource(R.string.cable_and_wifi), stringResource(R.string.about_cable))
    InfoRow(stringResource(R.string.source_code), "github.com/Vicente-PIlonetto/Ratatoskr")
}

@Composable
fun DiagnosticsScreen(state: app.ratatoskr.bt.HidState, netState: app.ratatoskr.net.NetState, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Palette.Pad).padding(horizontal = 28.dp, vertical = 20.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.diagnostics), style = Type.title, modifier = Modifier.weight(1f))
            FlatButton(stringResource(R.string.back), onBack)
        }
        Spacer(Modifier.height(12.dp))
        Text(Diagnostics.verdict(state), style = Type.body.copy(color = Diagnostics.verdictColor(state)))
        Spacer(Modifier.height(12.dp))
        Diagnostics.rows(state).forEach { (k, v) -> InfoRow(k, v) }
        SectionTitle(stringResource(R.string.cable_and_wifi))
        Diagnostics.netRows(netState).forEach { (k, v) -> InfoRow(k, v) }
    }
}
