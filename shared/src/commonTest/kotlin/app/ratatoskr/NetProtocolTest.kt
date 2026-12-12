package app.ratatoskr

import app.ratatoskr.core.hid.HidReports
import app.ratatoskr.core.net.NetCrypto
import app.ratatoskr.core.net.NetProtocol
import app.ratatoskr.core.net.hexToBytes
import app.ratatoskr.core.net.toHex
import com.ionspin.kotlin.bignum.integer.BigInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Vetores gerados com linux/ratatoskr (Python): os dois lados precisam calcular igual. Roda na JVM e no iOS. */
class NetProtocolTest {
    private val a = BigInteger.ONE.shl(255).or(BigInteger.fromInt(12345))
    private val b = BigInteger.ONE.shl(255).or(BigInteger.fromInt(67890))
    private val pubA = NetCrypto.publicKey(a)
    private val pubB = NetCrypto.publicKey(b)
    private val key = "728a3256cbddc883441c03e881c18ead3ba6b0d291d14e2b5bbd31aed57e4b8e".hexToBytes()

    @Test
    fun keyAndCodeMatchPython() {
        assertEquals("75558e8f8183d227", NetCrypto.fixed(pubA).copyOfRange(248, 256).toHex())
        assertContentEquals(key, NetCrypto.sessionKey(a, pubB, pubA, pubB))
        assertContentEquals(key, NetCrypto.sessionKey(b, pubA, pubA, pubB))
        assertEquals("354084", NetCrypto.pairCode(key))
    }

    @Test
    fun helloPacketMatchesPython() {
        val hello = NetProtocol.hello(ByteArray(16) { it.toByte() }, 7, ByteArray(16), 12, key)
        assertEquals(
            "54500110000102030405060708090a0b0c0d0e0f0000000000000007000000000000000000000000000000000c209b57494ebbdf7b35ae44ba0df89ba5",
            hello.toHex(),
        )
    }

    @Test
    fun authedPacketRoundTripAndTamper() {
        val pkt = NetProtocol.data(ByteArray(16), 42, ByteArray(16) { 9 }, listOf(HidReports.mouse(1, 3, -4, 0, 0)), key)
        val parsed = NetProtocol.parseAuthed(pkt, pkt.size, key)!!
        assertEquals(NetProtocol.DATA, parsed.type)
        assertEquals(42L, parsed.seq)
        pkt[pkt.size - 20] = (pkt[pkt.size - 20] + 1).toByte()
        assertNull(NetProtocol.parseAuthed(pkt, pkt.size, key))
        assertNull(NetProtocol.parseAuthed(pkt, pkt.size, ByteArray(32)))
    }

    @Test
    fun invalidPublicKeyIsRejected() {
        assertEquals(false, NetCrypto.isValidPublic(BigInteger.ONE))
        assertEquals(false, NetCrypto.isValidPublic(NetCrypto.P - BigInteger.ONE))
    }
}
