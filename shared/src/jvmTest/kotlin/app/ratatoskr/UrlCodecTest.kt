package app.ratatoskr

import app.ratatoskr.data.urlDecode
import app.ratatoskr.data.urlEncode
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.URLDecoder
import java.net.URLEncoder

/** Os nomes dos computadores já salvos foram codificados pelo URLEncoder do Java. */
class UrlCodecTest {
    private val samples = listOf("VIkoArch", "PC da sala", "Ação|teste%20+", "日本語 ✓", "", "a.b-c*d_e")

    @Test
    fun encodeMatchesJava() = samples.forEach { assertEquals(URLEncoder.encode(it, "UTF-8"), urlEncode(it)) }

    @Test
    fun decodeMatchesJava() = samples.forEach {
        val enc = URLEncoder.encode(it, "UTF-8")
        assertEquals(URLDecoder.decode(enc, "UTF-8"), urlDecode(enc))
    }
}
