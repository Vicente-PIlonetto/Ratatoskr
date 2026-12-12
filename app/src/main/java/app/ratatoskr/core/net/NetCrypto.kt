package app.ratatoskr.core.net

import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Pareamento por Diffie-Hellman (grupo MODP de 2048 bits, RFC 3526) com um código de 6 dígitos
 * derivado da chave, que a pessoa confere nos dois aparelhos. Depois, cada pacote leva HMAC-SHA256.
 * Precisa bater byte a byte com linux/trackpad-helper.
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
    val P = BigInteger(P_HEX, 16)
    private val G: BigInteger = BigInteger.valueOf(2)
    const val KEY_BYTES = 256

    fun newPrivate(random: SecureRandom = SecureRandom()): BigInteger = BigInteger(256, random).setBit(255)

    fun publicKey(priv: BigInteger): BigInteger = G.modPow(priv, P)

    fun isValidPublic(x: BigInteger) = x > BigInteger.ONE && x < P.subtract(BigInteger.ONE)

    fun fixed(x: BigInteger): ByteArray {
        val raw = x.toByteArray()
        val src = if (raw.size > KEY_BYTES) raw.copyOfRange(raw.size - KEY_BYTES, raw.size) else raw
        return ByteArray(KEY_BYTES).also { System.arraycopy(src, 0, it, KEY_BYTES - src.size, src.size) }
    }

    fun sessionKey(priv: BigInteger, otherPub: BigInteger, phonePub: BigInteger, pcPub: BigInteger): ByteArray {
        require(isValidPublic(otherPub)) { "chave pública inválida" }
        val shared = otherPub.modPow(priv, P)
        return sha256(fixed(shared), fixed(phonePub), fixed(pcPub))
    }

    fun pairCode(key: ByteArray): String {
        val h = sha256("trackpad-code".toByteArray(), key)
        val n = ByteBuffer.wrap(h, 0, 4).int.toLong() and 0xFFFFFFFFL
        return "%06d".format(n % 1_000_000)
    }

    fun sha256(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        parts.forEach(md::update)
        return md.digest()
    }

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach(m::update)
        return m.doFinal()
    }

    fun equalsConstantTime(a: ByteArray, b: ByteArray) = MessageDigest.isEqual(a, b)
}
