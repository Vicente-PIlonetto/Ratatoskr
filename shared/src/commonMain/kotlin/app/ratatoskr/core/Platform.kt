package app.ratatoskr.core

/** Exclusão mútua reentrante (synchronized na JVM, NSRecursiveLock no iOS). */
expect class Lock()

expect inline fun <T> Lock.withLock(block: () -> T): T

/** Milissegundos desde 1970. */
expect fun epochMillis(): Long

/** Roda [block] numa thread própria (leitura bloqueante de sockets). */
expect fun startThread(name: String, block: () -> Unit)

expect fun sha256(data: ByteArray): ByteArray

expect fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray

/** Bytes de um gerador criptográfico do sistema. */
expect fun secureRandomBytes(count: Int): ByteArray
