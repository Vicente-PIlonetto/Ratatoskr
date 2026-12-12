package app.ratatoskr.core.net

import app.ratatoskr.core.Lock
import app.ratatoskr.core.withLock
import kotlin.concurrent.Volatile

/** Para onde vai um pacote: um endereço UDP ou o cabo (há um só por transporte). */
sealed interface Endpoint {
    /** [host] é um IP numérico. */
    data class Udp(val host: String, val port: Int) : Endpoint
    data object Cable : Endpoint
}

interface PacketTransport {
    fun send(packet: ByteArray, to: Endpoint): Boolean
    /** Bloqueia lendo pacotes até o transporte fechar. */
    fun receiveLoop(onPacket: (ByteArray, Endpoint) -> Unit)
    fun close()
}

/**
 * Cabo: um fluxo de bytes (TCP do adb reverse, modo acessório USB ou usbmuxd no iPad), com
 * 2 bytes de tamanho na frente de cada pacote. [read] preenche o buffer e devolve quantos
 * bytes leu, ou -1 no fim; lê sempre com buffer grande (o modo acessório perde dados se a
 * leitura for menor que o pacote USB).
 */
class StreamTransport(
    private val read: (ByteArray) -> Int,
    private val write: (ByteArray) -> Unit,
    private val closer: () -> Unit,
    private val onClosed: () -> Unit,
) : PacketTransport {
    @Volatile private var closed = false
    private val writeLock = Lock()

    override fun send(packet: ByteArray, to: Endpoint): Boolean {
        if (closed) return false
        return try {
            writeLock.withLock { write(frame(packet)) }
            true
        } catch (e: Exception) {
            close()
            false
        }
    }

    override fun receiveLoop(onPacket: (ByteArray, Endpoint) -> Unit) {
        val buf = ByteArray(16384)
        val de = Deframer()
        try {
            while (!closed) {
                val n = read(buf)
                if (n < 0) break
                if (n == 0) continue
                de.feed(buf, n).forEach { onPacket(it, Endpoint.Cable) }
            }
        } catch (e: Exception) {
            // cabo desconectado
        }
        close()
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { closer() }
        onClosed()
    }
}
