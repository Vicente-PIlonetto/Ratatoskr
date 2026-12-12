package app.ratatoskr.core

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

actual class Lock actual constructor()

actual inline fun <T> Lock.withLock(block: () -> T): T = synchronized(this) { block() }

actual fun epochMillis(): Long = System.currentTimeMillis()

actual fun startThread(name: String, block: () -> Unit) {
    Thread(block, name).apply { isDaemon = true }.start()
}

actual fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

actual fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(data)
    }

private val random = SecureRandom()

actual fun secureRandomBytes(count: Int): ByteArray = ByteArray(count).also(random::nextBytes)

actual fun sleepNanos(nanos: Long) = java.util.concurrent.locks.LockSupport.parkNanos(nanos)
