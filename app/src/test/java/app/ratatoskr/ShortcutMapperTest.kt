package app.ratatoskr

import app.ratatoskr.core.engine.EngineSettings
import app.ratatoskr.core.engine.TrackpadEngine
import app.ratatoskr.core.gesture.GestureEvent
import app.ratatoskr.core.gesture.SwipeDirection
import app.ratatoskr.core.hid.HidReports
import app.ratatoskr.core.hid.KeyCodes
import app.ratatoskr.core.hid.KeyCombo
import app.ratatoskr.core.hid.ReportAggregator
import app.ratatoskr.core.shortcuts.Profile
import app.ratatoskr.core.shortcuts.ShortcutMapper
import app.ratatoskr.core.shortcuts.ShortcutPreset
import app.ratatoskr.core.shortcuts.ShortcutSuggestions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutMapperTest {
    @Test
    fun `padrao do windows`() {
        val none = emptyMap<Profile, Map<SwipeDirection, ShortcutPreset>>()
        assertEquals(KeyCombo(KeyCodes.MOD_GUI, KeyCodes.TAB), ShortcutMapper.comboFor(Profile.WINDOWS, SwipeDirection.UP, none))
        assertEquals(KeyCombo(KeyCodes.MOD_GUI, KeyCodes.D), ShortcutMapper.comboFor(Profile.WINDOWS, SwipeDirection.DOWN, none))
        assertEquals(KeyCombo(KeyCodes.MOD_CTRL or KeyCodes.MOD_GUI, KeyCodes.RIGHT), ShortcutMapper.comboFor(Profile.WINDOWS, SwipeDirection.LEFT, none))
        assertEquals(KeyCombo(KeyCodes.MOD_CTRL or KeyCodes.MOD_GUI, KeyCodes.LEFT), ShortcutMapper.comboFor(Profile.WINDOWS, SwipeDirection.RIGHT, none))
    }

    @Test
    fun `linux salvo substitui o padrao e nenhum desliga`() {
        val saved = mapOf(Profile.LINUX to ShortcutSuggestions.gnome)
        assertEquals(KeyCombo(KeyCodes.MOD_GUI, 0), ShortcutMapper.comboFor(Profile.LINUX, SwipeDirection.UP, saved))
        assertNull(ShortcutMapper.comboFor(Profile.LINUX, SwipeDirection.DOWN, saved))
        // O Windows continua com o padrão.
        assertEquals(KeyCombo(KeyCodes.MOD_GUI, KeyCodes.TAB), ShortcutMapper.comboFor(Profile.WINDOWS, SwipeDirection.UP, saved))
    }

    @Test
    fun `ids dos atalhos sao unicos e voltam do texto salvo`() {
        assertEquals(ShortcutPreset.entries.size, ShortcutPreset.entries.map { it.id }.toSet().size)
        ShortcutPreset.entries.forEach { assertEquals(it, ShortcutPreset.fromId(it.id)) }
    }

    @Test
    fun `super sozinho aperta e solta`() {
        assertEquals(listOf(HidReports.keyboard(KeyCodes.MOD_GUI), HidReports.keyboard(0)), KeyCombo(KeyCodes.MOD_GUI, 0).reports())
    }

    @Test
    fun `motor envia o atalho do gesto`() {
        val agg = ReportAggregator()
        val engine = TrackpadEngine(agg, { ShortcutMapper.comboFor(Profile.WINDOWS, it, emptyMap()) })
        engine.handle(GestureEvent.Swipe(SwipeDirection.UP))
        assertEquals(HidReports.keyboard(KeyCodes.MOD_GUI), agg.nextReports().single())
        assertEquals(HidReports.keyboard(KeyCodes.MOD_GUI, KeyCodes.TAB), agg.nextReports().single())
    }

    @Test
    fun `direcao da rolagem natural e invertida`() {
        val engine = TrackpadEngine(ReportAggregator(), { null })
        engine.settings = EngineSettings(naturalVertical = true, naturalHorizontal = true)
        val (v, h) = engine.toDetents(dx = 40f, dy = 40f)
        assertTrue(v > 0f && h < 0f)
        engine.settings = EngineSettings(naturalVertical = false, naturalHorizontal = false)
        val (v2, h2) = engine.toDetents(dx = 40f, dy = 40f)
        assertEquals(-1f, v2, 1e-5f)
        assertEquals(1f, h2, 1e-5f)
    }
}
