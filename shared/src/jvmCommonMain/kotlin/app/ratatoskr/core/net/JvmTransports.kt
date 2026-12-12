package app.ratatoskr.core.net

import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException

class UdpTransport : PacketTransport {
    private val socket = DatagramSocket().apply { broadcast = true }

    override fun send(packet: ByteArray, to: Endpoint): Boolean {
        val udp = to as? Endpoint.Udp ?: return false
        return try {
            socket.send(DatagramPacket(packet, packet.size, InetSocketAddress(InetAddress.getByName(udp.host), udp.port)))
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
            val host = p.address.hostAddress ?: continue
            onPacket(p.data.copyOf(p.length), Endpoint.Udp(host, p.port))
        }
    }

    override fun close() = socket.close()
}

/** Cabo a partir de streams Java (socket do adb reverse ou descritor do modo acessório). */
fun streamTransport(input: InputStream, output: OutputStream, closer: () -> Unit, onClosed: () -> Unit) =
    StreamTransport(
        read = { buf -> input.read(buf) },
        write = { bytes -> output.write(bytes); output.flush() },
        closer = closer,
        onClosed = onClosed,
    )
