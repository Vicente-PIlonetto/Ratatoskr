@file:OptIn(ExperimentalForeignApi::class)

package app.ratatoskr.ios

import app.ratatoskr.core.net.Endpoint
import app.ratatoskr.core.net.PacketTransport
import app.ratatoskr.core.net.StreamTransport
import app.ratatoskr.core.startThread
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.MemScope
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.AF_INET
import platform.posix.INADDR_ANY
import platform.posix.IPPROTO_UDP
import platform.posix.SHUT_RDWR
import platform.posix.SOCK_DGRAM
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_NOSIGPIPE
import platform.posix.SO_RCVTIMEO
import platform.posix.SO_REUSEADDR
import platform.posix.accept
import platform.posix.bind
import platform.posix.listen
import platform.posix.memset
import platform.posix.recv
import platform.posix.recvfrom
import platform.posix.send
import platform.posix.sendto
import platform.posix.setsockopt
import platform.posix.shutdown
import platform.posix.sockaddr_in
import platform.posix.socket
import platform.posix.socklen_tVar
import platform.posix.timeval
import platform.posix.usleep
import kotlin.concurrent.Volatile

private fun swap16(v: Int): Int = ((v and 0xFF) shl 8) or ((v shr 8) and 0xFF)

// in_addr guarda os 4 bytes na ordem da rede; no ARM (little-endian) o primeiro byte é o menos significativo.
internal fun ipToInAddr(ip: String): UInt {
    val p = ip.split('.').map { it.toUInt() }
    require(p.size == 4)
    return p[0] or (p[1] shl 8) or (p[2] shl 16) or (p[3] shl 24)
}

internal fun inAddrToIp(v: UInt): String = (0..3).joinToString(".") { ((v shr (8 * it)) and 0xFFu).toString() }

private fun MemScope.address(host: String?, port: Int): sockaddr_in {
    val a = alloc<sockaddr_in>()
    memset(a.ptr, 0, sizeOf<sockaddr_in>().convert())
    a.sin_len = sizeOf<sockaddr_in>().convert()
    a.sin_family = AF_INET.convert()
    a.sin_port = swap16(port).convert()
    a.sin_addr.s_addr = if (host == null) INADDR_ANY.convert() else ipToInAddr(host)
    return a
}

private fun setInt(fd: Int, option: Int, value: Int) = memScoped {
    val v = alloc<IntVar>()
    v.value = value
    setsockopt(fd, SOL_SOCKET, option, v.ptr, sizeOf<IntVar>().convert())
}

/** UDP só com destinos conhecidos: o iOS não deixa enviar broadcast sem permissão especial da Apple. */
class IosUdpTransport : PacketTransport {
    private val fd = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP)
    @Volatile private var closed = false

    init {
        memScoped {
            val a = address(null, 0)
            bind(fd, a.ptr.reinterpret(), sizeOf<sockaddr_in>().convert())
            // Acorda o recvfrom a cada meio segundo para ver se fechou.
            val t = alloc<timeval>()
            t.tv_sec = 0
            t.tv_usec = 500_000
            setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, t.ptr, sizeOf<timeval>().convert())
        }
    }

    override fun send(packet: ByteArray, to: Endpoint): Boolean {
        val udp = to as? Endpoint.Udp ?: return false
        if (closed || packet.isEmpty()) return false
        return memScoped {
            val a = address(udp.host, udp.port)
            packet.usePinned { p ->
                sendto(fd, p.addressOf(0), packet.size.convert(), 0, a.ptr.reinterpret(), sizeOf<sockaddr_in>().convert())
            } >= 0
        }
    }

    override fun receiveLoop(onPacket: (ByteArray, Endpoint) -> Unit) {
        val buf = ByteArray(2048)
        memScoped {
            val from = alloc<sockaddr_in>()
            val len = alloc<socklen_tVar>()
            while (!closed) {
                len.value = sizeOf<sockaddr_in>().convert()
                val n = buf.usePinned { p -> recvfrom(fd, p.addressOf(0), buf.size.convert(), 0, from.ptr.reinterpret(), len.ptr) }.toInt()
                if (n <= 0) continue
                onPacket(buf.copyOf(n), Endpoint.Udp(inAddrToIp(from.sin_addr.s_addr), swap16(from.sin_port.toInt())))
            }
        }
    }

    override fun close() {
        closed = true
        platform.posix.close(fd)
    }
}

/**
 * Cabo do iPad: o Ratatoskr do computador chega pelo usbmuxd numa porta TCP local deste
 * aparelho. Aceita uma conexão por vez e entrega o fluxo para [onClient].
 */
class CableListener(private val port: Int, private val onClient: (fd: Int) -> Unit) {
    private var started = false

    fun start() {
        if (started) return
        started = true
        startThread("cable-listen") {
            while (true) {
                val server = socket(AF_INET, SOCK_STREAM, 0)
                setInt(server, SO_REUSEADDR, 1)
                val ok = memScoped {
                    val a = address("127.0.0.1", port)
                    bind(server, a.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) == 0 && listen(server, 1) == 0
                }
                while (ok) {
                    val c = accept(server, null, null)
                    if (c < 0) break // o sistema derrubou o socket (app em segundo plano): abre outro
                    setInt(c, SO_NOSIGPIPE, 1)
                    onClient(c)
                }
                platform.posix.close(server)
                usleep(1_000_000u)
            }
        }
    }
}

/** Fluxo com 2 bytes de tamanho por pacote sobre um socket TCP já aberto. */
fun socketStream(fd: Int, onClosed: () -> Unit) = StreamTransport(
    read = { buf ->
        val n = buf.usePinned { p -> recv(fd, p.addressOf(0), buf.size.convert(), 0) }.toInt()
        if (n <= 0) -1 else n
    },
    write = { data ->
        var off = 0
        while (off < data.size) {
            val n = data.usePinned { p -> send(fd, p.addressOf(off), (data.size - off).convert(), 0) }.toInt()
            if (n <= 0) throw IllegalStateException("cabo fechado")
            off += n
        }
    },
    closer = {
        shutdown(fd, SHUT_RDWR)
        platform.posix.close(fd)
    },
    onClosed = onClosed,
)
