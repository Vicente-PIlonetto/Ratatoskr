package app.ratatoskr.core.shortcuts

import app.ratatoskr.core.gesture.SwipeDirection
import app.ratatoskr.core.hid.KeyCodes.A
import app.ratatoskr.core.hid.KeyCodes.D
import app.ratatoskr.core.hid.KeyCodes.LEFT
import app.ratatoskr.core.hid.KeyCodes.MOD_ALT
import app.ratatoskr.core.hid.KeyCodes.MOD_CTRL
import app.ratatoskr.core.hid.KeyCodes.MOD_GUI
import app.ratatoskr.core.hid.KeyCodes.PAGE_DOWN
import app.ratatoskr.core.hid.KeyCodes.PAGE_UP
import app.ratatoskr.core.hid.KeyCodes.RIGHT
import app.ratatoskr.core.hid.KeyCodes.TAB
import app.ratatoskr.core.hid.KeyCodes.W
import app.ratatoskr.core.hid.KeyCombo

enum class Profile(val label: String) { WINDOWS("Windows"), LINUX("Linux") }

/** Atalhos que podem ser associados aos gestos de três dedos. O id é o que fica salvo. */
enum class ShortcutPreset(val id: String, val label: String, val combo: KeyCombo?) {
    NONE("none", "Nenhum", null),
    WIN_TAB("win_tab", "Win+Tab", KeyCombo(MOD_GUI, TAB)),
    WIN_D("win_d", "Win+D", KeyCombo(MOD_GUI, D)),
    CTRL_WIN_LEFT("ctrl_win_left", "Ctrl+Win+Esquerda", KeyCombo(MOD_CTRL or MOD_GUI, LEFT)),
    CTRL_WIN_RIGHT("ctrl_win_right", "Ctrl+Win+Direita", KeyCombo(MOD_CTRL or MOD_GUI, RIGHT)),
    ALT_TAB("alt_tab", "Alt+Tab", KeyCombo(MOD_ALT, TAB)),
    SUPER("super", "Super", KeyCombo(MOD_GUI, 0)),
    SUPER_A("super_a", "Super+A", KeyCombo(MOD_GUI, A)),
    SUPER_W("super_w", "Super+W", KeyCombo(MOD_GUI, W)),
    SUPER_D("super_d", "Super+D", KeyCombo(MOD_GUI, D)),
    CTRL_SUPER_LEFT("ctrl_super_left", "Ctrl+Super+Esquerda", KeyCombo(MOD_CTRL or MOD_GUI, LEFT)),
    CTRL_SUPER_RIGHT("ctrl_super_right", "Ctrl+Super+Direita", KeyCombo(MOD_CTRL or MOD_GUI, RIGHT)),
    CTRL_ALT_LEFT("ctrl_alt_left", "Ctrl+Alt+Esquerda", KeyCombo(MOD_CTRL or MOD_ALT, LEFT)),
    CTRL_ALT_RIGHT("ctrl_alt_right", "Ctrl+Alt+Direita", KeyCombo(MOD_CTRL or MOD_ALT, RIGHT)),
    SUPER_PAGE_UP("super_pgup", "Super+Page Up", KeyCombo(MOD_GUI, PAGE_UP)),
    SUPER_PAGE_DOWN("super_pgdn", "Super+Page Down", KeyCombo(MOD_GUI, PAGE_DOWN));

    companion object {
        fun fromId(id: String?): ShortcutPreset? = entries.firstOrNull { it.id == id }
    }
}

typealias SwipeMap = Map<SwipeDirection, ShortcutPreset>

/** Sugestões prontas. Deslizar para a esquerda leva à área de trabalho da direita, como no Windows. */
object ShortcutSuggestions {
    val windows: SwipeMap = mapOf(
        SwipeDirection.UP to ShortcutPreset.WIN_TAB,
        SwipeDirection.DOWN to ShortcutPreset.WIN_D,
        SwipeDirection.LEFT to ShortcutPreset.CTRL_WIN_RIGHT,
        SwipeDirection.RIGHT to ShortcutPreset.CTRL_WIN_LEFT,
    )
    val kde: SwipeMap = mapOf(
        SwipeDirection.UP to ShortcutPreset.SUPER_W,
        SwipeDirection.DOWN to ShortcutPreset.SUPER_D,
        SwipeDirection.LEFT to ShortcutPreset.CTRL_SUPER_RIGHT,
        SwipeDirection.RIGHT to ShortcutPreset.CTRL_SUPER_LEFT,
    )
    val gnome: SwipeMap = mapOf(
        SwipeDirection.UP to ShortcutPreset.SUPER,
        SwipeDirection.DOWN to ShortcutPreset.NONE,
        SwipeDirection.LEFT to ShortcutPreset.CTRL_ALT_RIGHT,
        SwipeDirection.RIGHT to ShortcutPreset.CTRL_ALT_LEFT,
    )
    /** Hyprland não tem esses atalhos por padrão: o README mostra os binds correspondentes. */
    val hyprland: SwipeMap = mapOf(
        SwipeDirection.UP to ShortcutPreset.NONE,
        SwipeDirection.DOWN to ShortcutPreset.NONE,
        SwipeDirection.LEFT to ShortcutPreset.CTRL_SUPER_RIGHT,
        SwipeDirection.RIGHT to ShortcutPreset.CTRL_SUPER_LEFT,
    )
    val linuxDefault: SwipeMap = hyprland

    fun defaultFor(profile: Profile): SwipeMap = when (profile) {
        Profile.WINDOWS -> windows
        Profile.LINUX -> linuxDefault
    }
}

object ShortcutMapper {
    /** Atalho do gesto para o perfil, usando o que foi salvo ou o padrão do perfil. */
    fun comboFor(profile: Profile, direction: SwipeDirection, saved: Map<Profile, SwipeMap>): KeyCombo? {
        val preset = saved[profile]?.get(direction) ?: ShortcutSuggestions.defaultFor(profile)[direction]
        return preset?.combo
    }
}
