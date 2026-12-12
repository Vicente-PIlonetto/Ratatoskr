@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package app.ratatoskr.ios

import app.ratatoskr.core.net.Endpoint
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.get
import kotlinx.cinterop.reinterpret
import platform.Foundation.NSData
import platform.Foundation.NSNetService
import platform.Foundation.NSNetServiceBrowser
import platform.Foundation.NSNetServiceBrowserDelegateProtocol
import platform.Foundation.NSNetServiceDelegateProtocol
import platform.darwin.NSObject

/**
 * Acha o Ratatoskr dos computadores da rede pelo Bonjour (_ratatoskr._udp). É o jeito de
 * descobrir no iPad, que não pode mandar broadcast. Roda na thread principal.
 */
class Bonjour : NSObject(), NSNetServiceBrowserDelegateProtocol, NSNetServiceDelegateProtocol {
    private val browser = NSNetServiceBrowser()
    private val pending = mutableListOf<NSNetService>()
    private val found = mutableMapOf<String, Endpoint.Udp>()

    val targets: List<Endpoint.Udp> get() = found.values.toList()

    fun start() {
        browser.delegate = this
        browser.searchForServicesOfType("_ratatoskr._udp.", inDomain = "local.")
    }

    @ObjCSignatureOverride
    override fun netServiceBrowser(browser: NSNetServiceBrowser, didFindService: NSNetService, moreComing: Boolean) {
        pending += didFindService
        didFindService.delegate = this
        didFindService.resolveWithTimeout(5.0)
    }

    @ObjCSignatureOverride
    override fun netServiceBrowser(browser: NSNetServiceBrowser, didRemoveService: NSNetService, moreComing: Boolean) {
        found.remove(didRemoveService.name)
        pending.remove(didRemoveService)
    }

    override fun netServiceDidResolveAddress(sender: NSNetService) {
        pending.remove(sender)
        val ip = sender.addresses?.firstNotNullOfOrNull { (it as? NSData)?.let(::ipv4) } ?: return
        found[sender.name] = Endpoint.Udp(ip, sender.port.toInt())
    }

    /** sockaddr_in: tamanho, família (2 = IPv4), porta, 4 bytes do endereço. */
    private fun ipv4(data: NSData): String? {
        if (data.length.toInt() < 8) return null
        val b = data.bytes?.reinterpret<UByteVar>() ?: return null
        if (b[1].toInt() != 2) return null
        return (4..7).joinToString(".") { b[it].toString() }
    }
}
