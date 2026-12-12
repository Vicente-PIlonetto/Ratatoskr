package app.ratatoskr.core.net

import app.ratatoskr.core.hid.HidReport
import com.ionspin.kotlin.bignum.integer.BigInteger

/** Formato dos pacotes trocados com linux/ratatoskr (UDP no Wi-Fi, com tamanho na frente no cabo). */
object NetProtocol {
    /** UDP: descoberta, pareamento e sessão pelo Wi-Fi. */
    const val DATA_PORT = 47822
    /** TCP em 127.0.0.1 no celular, levado ao PC pelo adb reverse (cabo). */
    const val CABLE_PORT = 47824
    const val VERSION = 1

    const val DISCOVER = 0x01
    const val ANNOUNCE = 0x02
    const val HELLO = 0x10
    const val WELCOME = 0x11
    const val DATA = 0x12
    const val PING = 0x13
    const val PONG = 0x14
    const val BYE = 0x15
    const val PAIR_HELLO = 0x20
    const val PAIR_REPLY = 0x21
    const val PAIR_CONFIRM = 0x22
    const val PAIR_DONE = 0x23
    const val PAIR_REJECT = 0x24

    const val ID_LEN = 16
    const val TAG_LEN = 16
    const val AUTH_HEADER = 4 + ID_LEN + 8

    private fun header(type: Int) = byteArrayOf('T'.code.toByte(), 'P'.code.toByte(), VERSION.toByte(), type.toByte())

    fun peekType(data: ByteArray, length: Int = data.size): Int? {
        if (length < 4 || data[0] != 'T'.code.toByte() || data[1] != 'P'.code.toByte() || data[2].toInt() != VERSION) return null
        return data[3].toInt() and 0xFF
    }

    private fun name(name: String): ByteArray {
        var raw = name.encodeToByteArray()
        if (raw.size > 60) raw = raw.copyOf(60)
        return byteArrayOf(raw.size.toByte()) + raw
    }

    private fun readName(data: ByteArray, offset: Int, length: Int): String? {
        if (offset >= length) return null
        val n = data[offset].toInt() and 0xFF
        if (offset + 1 + n > length) return null
        return data.decodeToString(offset + 1, offset + 1 + n)
    }

    // ------------------------------------------------------------ descoberta (sem autenticação)

    fun discover(phoneId: ByteArray) = header(DISCOVER) + phoneId

    /** [btAddress]: adaptador Bluetooth do computador, para o app saber que é o mesmo PC. */
    data class Announce(val pcId: ByteArray, val port: Int, val name: String, val btAddress: String?)

    fun parseAnnounce(data: ByteArray, length: Int): Announce? {
        if (peekType(data, length) != ANNOUNCE || length < 4 + ID_LEN + 3) return null
        val id = data.copyOfRange(4, 4 + ID_LEN)
        val port = ((data[4 + ID_LEN].toInt() and 0xFF) shl 8) or (data[5 + ID_LEN].toInt() and 0xFF)
        val name = readName(data, 6 + ID_LEN, length) ?: return null
        val after = 6 + ID_LEN + 1 + (data[6 + ID_LEN].toInt() and 0xFF)
        val bt = if (length >= after + 7 && data[after].toInt() == 6) {
            (1..6).joinToString(":") { hex2(data[after + it]).uppercase() }
        } else {
            null
        }
        return Announce(id, port, name, bt)
    }

    // ------------------------------------------------------------ pacotes autenticados

    fun authed(type: Int, phoneId: ByteArray, seq: Long, payload: ByteArray, key: ByteArray): ByteArray {
        val body = header(type) + phoneId + longBytes(seq) + payload
        return body + NetCrypto.hmac(key, body).copyOf(TAG_LEN)
    }

    class Authed(val type: Int, val seq: Long, val payload: ByteArray)

    fun parseAuthed(data: ByteArray, length: Int, key: ByteArray): Authed? {
        val type = peekType(data, length) ?: return null
        if (length < AUTH_HEADER + TAG_LEN) return null
        val body = data.copyOf(length - TAG_LEN)
        val tag = data.copyOfRange(length - TAG_LEN, length)
        if (!NetCrypto.equalsConstantTime(NetCrypto.hmac(key, body).copyOf(TAG_LEN), tag)) return null
        val seq = readLong(body, 4 + ID_LEN)
        return Authed(type, seq, body.copyOfRange(AUTH_HEADER, body.size))
    }

    fun hello(phoneId: ByteArray, seq: Long, nonce: ByteArray, wheelMultiplier: Int, key: ByteArray) =
        authed(HELLO, phoneId, seq, nonce + byteArrayOf(wheelMultiplier.toByte()), key)

    fun data(phoneId: ByteArray, seq: Long, session: ByteArray, reports: List<HidReport>, key: ByteArray): ByteArray {
        var body = session + byteArrayOf(reports.size.toByte())
        reports.forEach { body += byteArrayOf(it.id.toByte(), it.data.size.toByte()) + it.data }
        return authed(DATA, phoneId, seq, body, key)
    }

    fun ping(phoneId: ByteArray, seq: Long, session: ByteArray, buttons: Int, keyboard: ByteArray, key: ByteArray) =
        authed(PING, phoneId, seq, session + byteArrayOf(buttons.toByte()) + keyboard.copyOf(8), key)

    fun bye(phoneId: ByteArray, seq: Long, session: ByteArray, key: ByteArray) = authed(BYE, phoneId, seq, session, key)

    // ------------------------------------------------------------ pareamento

    fun pairHello(phoneId: ByteArray, pub: BigInteger, phoneName: String) =
        header(PAIR_HELLO) + phoneId + NetCrypto.fixed(pub) + name(phoneName)

    data class PairReply(val pcId: ByteArray, val pub: BigInteger, val name: String)

    fun parsePairReply(data: ByteArray, length: Int): PairReply? {
        if (peekType(data, length) != PAIR_REPLY || length < 4 + ID_LEN + NetCrypto.KEY_BYTES + 1) return null
        val id = data.copyOfRange(4, 4 + ID_LEN)
        val pub = NetCrypto.fromBytes(data.copyOfRange(4 + ID_LEN, 4 + ID_LEN + NetCrypto.KEY_BYTES))
        val name = readName(data, 4 + ID_LEN + NetCrypto.KEY_BYTES, length) ?: return null
        return PairReply(id, pub, name)
    }

    fun pairConfirm(phoneId: ByteArray, key: ByteArray) =
        header(PAIR_CONFIRM) + phoneId + NetCrypto.hmac(key, "phone-confirm".encodeToByteArray())

    /** Confere o PAIR_DONE do computador; devolve o id dele. */
    fun parsePairDone(data: ByteArray, length: Int, key: ByteArray): ByteArray? {
        if (peekType(data, length) != PAIR_DONE || length < 4 + ID_LEN + 32) return null
        val mac = data.copyOfRange(4 + ID_LEN, 4 + ID_LEN + 32)
        if (!NetCrypto.equalsConstantTime(mac, NetCrypto.hmac(key, "pc-confirm".encodeToByteArray()))) return null
        return data.copyOfRange(4, 4 + ID_LEN)
    }
}

/** Cabo: cada pacote vai com 2 bytes de tamanho na frente. */
fun frame(packet: ByteArray): ByteArray =
    byteArrayOf((packet.size shr 8).toByte(), packet.size.toByte()) + packet

/** Junta pedaços de um fluxo e devolve os pacotes completos. */
class Deframer {
    private var buf = ByteArray(0)

    fun feed(chunk: ByteArray, length: Int = chunk.size): List<ByteArray> {
        buf += chunk.copyOf(length)
        val out = ArrayList<ByteArray>(1)
        while (buf.size >= 2) {
            val n = ((buf[0].toInt() and 0xFF) shl 8) or (buf[1].toInt() and 0xFF)
            if (buf.size < 2 + n) break
            out += buf.copyOfRange(2, 2 + n)
            buf = buf.copyOfRange(2 + n, buf.size)
        }
        return out
    }
}

private const val HEX = "0123456789abcdef"

internal fun hex2(b: Byte): String {
    val v = b.toInt() and 0xFF
    return "${HEX[v shr 4]}${HEX[v and 0xF]}"
}

fun ByteArray.toHex(): String = joinToString("") { hex2(it) }
fun String.hexToBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
