@file:OptIn(ExperimentalForeignApi::class)

package app.ratatoskr.core

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CCHmac
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.CoreCrypto.kCCHmacAlgSHA256
import platform.Foundation.NSDate
import platform.Foundation.NSRecursiveLock
import platform.Foundation.NSThread
import platform.Foundation.timeIntervalSince1970
import platform.Security.SecRandomCopyBytes
import platform.Security.kSecRandomDefault

actual class Lock actual constructor() {
    @PublishedApi
    internal val lock = NSRecursiveLock()
}

actual inline fun <T> Lock.withLock(block: () -> T): T {
    lock.lock()
    try {
        return block()
    } finally {
        lock.unlock()
    }
}

actual fun epochMillis(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()

actual fun startThread(name: String, block: () -> Unit) {
    val thread = NSThread(block = block)
    thread.name = name
    thread.start()
}

// Um byte a mais evita endereço de array vazio; o tamanho passado continua o real.
private inline fun <R> ByteArray.pinnedPlusOne(action: (CPointer<ByteVar>) -> R): R =
    (this + 0).usePinned { action(it.addressOf(0)) }

actual fun sha256(data: ByteArray): ByteArray {
    val out = ByteArray(CC_SHA256_DIGEST_LENGTH)
    data.pinnedPlusOne { src ->
        out.usePinned { dst -> CC_SHA256(src, data.size.convert(), dst.addressOf(0).reinterpret<UByteVar>()) }
    }
    return out
}

actual fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
    val out = ByteArray(CC_SHA256_DIGEST_LENGTH)
    key.pinnedPlusOne { k ->
        data.pinnedPlusOne { d ->
            out.usePinned { o ->
                CCHmac(kCCHmacAlgSHA256, k, key.size.convert(), d, data.size.convert(), o.addressOf(0))
            }
        }
    }
    return out
}

actual fun secureRandomBytes(count: Int): ByteArray {
    val out = ByteArray(count)
    if (count == 0) return out
    val status = out.usePinned { SecRandomCopyBytes(kSecRandomDefault, count.convert(), it.addressOf(0)) }
    check(status == 0) { "SecRandomCopyBytes falhou: $status" }
    return out
}

actual fun sleepNanos(nanos: Long) {
    if (nanos > 0) platform.posix.usleep((nanos / 1000).toUInt())
}

actual fun boostCurrentThread() {
    NSThread.setThreadPriority(1.0)
}
