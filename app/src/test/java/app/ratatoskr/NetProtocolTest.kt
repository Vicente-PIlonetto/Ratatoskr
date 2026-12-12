package app.ratatoskr

import app.ratatoskr.core.hid.HidReports
import app.ratatoskr.core.net.NetCrypto
import app.ratatoskr.core.net.NetProtocol
import app.ratatoskr.core.net.hexToBytes
import app.ratatoskr.core.net.toHex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigInteger

/** Vetores gerados com linux/trackpad-helper: os dois lados precisam calcular igual. */
class NetProtocolTest {
    private val a = BigInteger.ONE.shiftLeft(255).or(BigInteger.valueOf(12345))
    private val b = BigInteger.ONE.shiftLeft(255).or(BigInteger.valueOf(67890))
    private val pubA = NetCrypto.publicKey(a)
    private val pubB = NetCrypto.publicKey(b)
    private val key = "728a3256cbddc883441c03e881c18ead3ba6b0d291d14e2b5bbd31aed57e4b8e".hexToBytes()

    @Test
    fun `chave e codigo batem com o python`() {
        assertEquals("75558e8f8183d227", NetCrypto.fixed(pubA).copyOfRange(248, 256).toHex())
        assertArrayEquals(key, NetCrypto.sessionKey(a, pubB, pubA, pubB))
        assertArrayEquals(key, NetCrypto.sessionKey(b, pubA, pubA, pubB))
        assertEquals("354084", NetCrypto.pairCode(key))
    }

    @Test
    fun `pacote hello bate com o python`() {
        val hello = NetProtocol.hello(ByteArray(16) { it.toByte() }, 7, ByteArray(16), 12, key)
        assertEquals(
            "54500110000102030405060708090a0b0c0d0e0f0000000000000007000000000000000000000000000000000c209b57494ebbdf7b35ae44ba0df89ba5",
            hello.toHex(),
        )
    }

    @Test
    fun `pacote autenticado ida e volta e rejeita alteracao`() {
        val pkt = NetProtocol.data(ByteArray(16), 42, ByteArray(16) { 9 }, listOf(HidReports.mouse(1, 3, -4, 0, 0)), key)
        val parsed = NetProtocol.parseAuthed(pkt, pkt.size, key)!!
        assertEquals(NetProtocol.DATA, parsed.type)
        assertEquals(42L, parsed.seq)
        pkt[pkt.size - 20] = (pkt[pkt.size - 20] + 1).toByte()
        assertNull(NetProtocol.parseAuthed(pkt, pkt.size, key))
        assertNull(NetProtocol.parseAuthed(pkt, pkt.size, ByteArray(32)))
    }

    @Test
    fun `chave publica invalida e recusada`() {
        assertEquals(false, NetCrypto.isValidPublic(BigInteger.ONE))
        assertEquals(false, NetCrypto.isValidPublic(NetCrypto.P.subtract(BigInteger.ONE)))
    }
}
