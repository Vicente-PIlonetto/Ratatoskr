@file:OptIn(ExperimentalForeignApi::class)

package app.ratatoskr.ios

import app.ratatoskr.core.net.Endpoint
import app.ratatoskr.core.net.NetProtocol
import app.ratatoskr.core.net.PacketTransport
import app.ratatoskr.net.NetManager
import app.ratatoskr.net.NetPlatform
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.UIKit.UIDevice
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.posix.AF_INET
import platform.posix.INET_ADDRSTRLEN
import platform.posix.addrinfo
import platform.posix.freeaddrinfo
import platform.posix.getaddrinfo
import platform.posix.inet_ntop
import platform.posix.memset
import platform.posix.sizeof
import platform.posix.sockaddr_in

/** A parte iPad da conexão: Bonjour na rede e o cabo pelo usbmuxd. */
class IosNet : NetPlatform {
    lateinit var net: NetManager

    private val bonjour = Bonjour()
    private val cable = CableListener(NetProtocol.CABLE_PORT) { fd ->
        dispatch_async(dispatch_get_main_queue()) {
            // Uma conexão nova do computador substitui a anterior (o cabo foi religado).
            net.attachCable(KIND_USB, replace = true) { onClosed -> socketStream(fd, onClosed) }
        }
    }

    /** Chamado quando o NetManager fica pronto. */
    fun onReady() {
        bonjour.start()
        cable.start()
    }

    override fun newUdpTransport(): PacketTransport = IosUdpTransport()

    override fun discoveryTargets(): List<Endpoint.Udp> = bonjour.targets

    override fun resolve(host: String): String? = memScoped {
        val hints = alloc<addrinfo>()
        memset(hints.ptr, 0, sizeof<addrinfo>().convert())
        hints.ai_family = AF_INET
        val res = alloc<CPointerVar<addrinfo>>()
        if (getaddrinfo(host, null, hints.ptr, res.ptr) != 0) return@memScoped null
        val first = res.value ?: return@memScoped null
        val sa = first.pointed.ai_addr?.reinterpret<sockaddr_in>()
        val text = allocArray<ByteVar>(INET_ADDRSTRLEN)
        val out = sa?.let { inet_ntop(AF_INET, it.pointed.sin_addr.ptr, text, INET_ADDRSTRLEN.convert())?.toKString() }
        freeaddrinfo(first)
        out
    }

    override fun deviceName(): String = UIDevice.currentDevice.name

    private companion object {
        const val KIND_USB = "usb"
    }
}
