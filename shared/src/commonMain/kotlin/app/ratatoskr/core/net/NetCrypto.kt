package app.ratatoskr.core.net

import app.ratatoskr.core.hmacSha256
import app.ratatoskr.core.secureRandomBytes
import com.ionspin.kotlin.bignum.integer.BigInteger
import com.ionspin.kotlin.bignum.integer.Sign
import com.ionspin.kotlin.bignum.modular.ModularBigInteger

/**
 * Pareamento por Diffie-Hellman (grupo MODP de 2048 bits, RFC 3526) com um código de 6 dígitos
 * derivado da chave, que a pessoa confere nos dois aparelhos. Depois, cada pacote leva HMAC-SHA256.
 * Precisa bater byte a byte com linux/ratatoskr/protocol.py.
 */
object NetCrypto {
    private const val P_HEX =
        "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74" +
            "020BBEA63B139B22514A08798E3404DDEF9519B3CD3A431B302B0A6DF25F1437" +
            "4FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED" +
            "EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF05" +
            "98DA48361C55D39A69163FA8FD24CF5F83655D23DCA3AD961C62F356208552BB" +
            "9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3B" +
            "E39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF695581718" +
            "3995497CEA956AE515D2261898FA051015728E5A8AACAA68FFFFFFFFFFFFFFFF"
    val P: BigInteger = BigInteger.parseString(P_HEX, 16)
    private val G: BigInteger = BigInteger.fromInt(2)
    private val modP = ModularBigInteger.creatorForModulo(P)
    const val KEY_BYTES = 256

    /** Chave privada de 256 bits com o bit mais alto ligado. */
    fun newPrivate(): BigInteger {
        val raw = secureRandomBytes(32)
        raw[0] = (raw[0].toInt() or 0x80).toByte()
        return fromBytes(raw)
    }

    fun fromBytes(bytes: ByteArray): BigInteger = BigInteger.fromByteArray(bytes, Sign.POSITIVE)

    private fun modPow(base: BigInteger, exponent: BigInteger): BigInteger =
        modP.fromBigInteger(base).pow(exponent).toBigInteger()

    fun publicKey(priv: BigInteger): BigInteger = modPow(G, priv)

    fun isValidPublic(x: BigInteger) = x > BigInteger.ONE && x < P - BigInteger.ONE

    /** Representação de [KEY_BYTES] bytes, big-endian, com zeros à esquerda. */
    fun fixed(x: BigInteger): ByteArray {
        val raw = x.toByteArray()
        val src = if (raw.size > KEY_BYTES) raw.copyOfRange(raw.size - KEY_BYTES, raw.size) else raw
        return ByteArray(KEY_BYTES).also { src.copyInto(it, KEY_BYTES - src.size) }
    }

    fun sessionKey(priv: BigInteger, otherPub: BigInteger, phonePub: BigInteger, pcPub: BigInteger): ByteArray {
        require(isValidPublic(otherPub)) { "invalid public key" }
        val shared = modPow(otherPub, priv)
        return sha256(fixed(shared), fixed(phonePub), fixed(pcPub))
    }

    fun pairCode(key: ByteArray): String {
        val h = sha256("trackpad-code".encodeToByteArray(), key)
        val n = readUInt32(h, 0)
        return (n % 1_000_000).toString().padStart(6, '0')
    }

    fun sha256(vararg parts: ByteArray): ByteArray = app.ratatoskr.core.sha256(concat(parts))

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray = hmacSha256(key, concat(parts))

    fun equalsConstantTime(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].toInt() xor b[i].toInt())
        return diff == 0
    }

    private fun concat(parts: Array<out ByteArray>): ByteArray {
        val out = ByteArray(parts.sumOf { it.size })
        var at = 0
        for (p in parts) {
            p.copyInto(out, at)
            at += p.size
        }
        return out
    }
}

internal fun readUInt32(b: ByteArray, at: Int): Long =
    ((b[at].toLong() and 0xFF) shl 24) or ((b[at + 1].toLong() and 0xFF) shl 16) or
        ((b[at + 2].toLong() and 0xFF) shl 8) or (b[at + 3].toLong() and 0xFF)

internal fun readLong(b: ByteArray, at: Int): Long {
    var v = 0L
    for (i in 0 until 8) v = (v shl 8) or (b[at + i].toLong() and 0xFF)
    return v
}

internal fun longBytes(v: Long): ByteArray = ByteArray(8) { i -> (v ushr (56 - 8 * i)).toByte() }
