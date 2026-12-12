package app.ratatoskr.core.net

import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketException

/** Para onde vai um pacote: um endereço UDP ou o cabo (há um só por transporte). */
sealed interface Endpoint {
    data class Udp(val address: InetSocketAddress) : Endpoint
    data object Cable : Endpoint
}

interface PacketTransport {
    fun send(packet: ByteArray, to: Endpoint): Boolean
    /** Bloqueia lendo pacotes até o transporte fechar. */
    fun receiveLoop(onPacket: (ByteArray, Endpoint) -> Unit)
    fun close()
}

class UdpTransport : PacketTransport {
    private val socket = DatagramSocket().apply { broadcast = true }

    override fun send(packet: ByteArray, to: Endpoint): Boolean {
        val addr = (to as? Endpoint.Udp)?.address ?: return false
        return try {
            socket.send(DatagramPacket(packet, packet.size, addr))
            true
        } catch (e: Exception) {
            false
        }
    }

    override fun receiveLoop(onPacket: (ByteArray, Endpoint) -> Unit) {
        val buf = ByteArray(4096)
        while (!socket.isClosed) {
            val p = DatagramPacket(buf, buf.size)
            try {
                socket.receive(p)
            } catch (e: SocketException) {
                break
            } catch (e: Exception) {
                continue
            }
            onPacket(p.data.copyOf(p.length), Endpoint.Udp(InetSocketAddress(p.address, p.port)))
        }
    }

    override fun close() = socket.close()
}

/**
 * Cabo: TCP do adb reverse ou o modo acessório USB. Lê sempre com buffer grande (o modo
 * acessório perde dados se a leitura for menor que o pacote USB).
 */
class StreamTransport(
    private val input: InputStream,
    private val output: OutputStream,
    private val closer: () -> Unit,
    private val onClosed: () -> Unit,
) : PacketTransport {
    @Volatile private var closed = false
    private val writeLock = Any()

    override fun send(packet: ByteArray, to: Endpoint): Boolean {
        if (closed) return false
        return try {
            synchronized(writeLock) {
                output.write(frame(packet))
                output.flush()
            }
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
                val n = input.read(buf)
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
