package app.ratatoskr

import app.ratatoskr.resources.Res
import app.ratatoskr.resources.connected_via
import app.ratatoskr.resources.profile_note
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.junit.Assert.assertEquals
import org.junit.Test

class ResourcesTest {
    @Test
    fun apostropheAndArguments() = runBlocking {
        assertEquals("Each computer's profile is chosen on the connection screen.", getString(Res.string.profile_note))
        assertEquals("Connected via cable", getString(Res.string.connected_via, "cable"))
    }
}
