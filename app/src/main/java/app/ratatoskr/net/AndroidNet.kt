package app.ratatoskr.net

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.core.content.ContextCompat
import app.ratatoskr.core.net.Endpoint
import app.ratatoskr.core.net.NetProtocol
import app.ratatoskr.core.net.PacketTransport
import app.ratatoskr.core.net.UdpTransport
import app.ratatoskr.core.net.streamTransport
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors

/**
 * A parte Android da conexão: broadcast na rede local, Wi-Fi de baixa latência,
 * cabo pelo túnel do adb e cabo como acessório USB. [net] é ligado depois de criado.
 */
class AndroidNet(private val context: Context) : NetPlatform {
    lateinit var net: NetManager

    private val main = Handler(Looper.getMainLooper())
    private val bg = Executors.newSingleThreadExecutor { r -> Thread(r, "cable-probe").apply { isDaemon = true } }
    private var probing = false
    private var receiverOn = false

    private val wifiLock: WifiManager.WifiLock? = run {
        val wm = context.applicationContext.getSystemService(WifiManager::class.java) ?: return@run null
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            @Suppress("DEPRECATION")
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wm.createWifiLock(mode, "ratatoskr").apply { setReferenceCounted(false) }
    }

    /** Chamado quando o NetManager fica pronto. */
    fun onReady() {
        if (!receiverOn) {
            receiverOn = true
            ContextCompat.registerReceiver(
                context, usbReceiver,
                IntentFilter().apply {
                    addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED)
                    addAction(ACTION_USB_PERMISSION)
                },
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        checkAccessories()
    }

    override fun newUdpTransport(): PacketTransport = UdpTransport()

    override fun discoveryTargets(): List<Endpoint.Udp> =
        broadcastAddresses().map { Endpoint.Udp(it.hostAddress ?: "", NetProtocol.DATA_PORT) }

    override fun resolve(host: String): String? = runCatching { InetAddress.getByName(host).hostAddress }.getOrNull()

    override fun deviceName(): String =
        android.provider.Settings.Global.getString(context.contentResolver, android.provider.Settings.Global.DEVICE_NAME)
            ?.takeIf { it.isNotBlank() } ?: Build.MODEL

    override fun wifiLowLatency(on: Boolean) {
        if (on) wifiLock?.acquire() else wifiLock?.release()
    }

    override fun onDiscoveryTick(cableAttached: Boolean) {
        if (!cableAttached) probeAdb()
    }

    private fun broadcastAddresses(): List<InetAddress> {
        val out = mutableListOf<InetAddress>(InetAddress.getByName("255.255.255.255"))
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return out
        val lp = cm.getLinkProperties(cm.activeNetwork) ?: return out
        for (la in lp.linkAddresses) {
            val a = la.address as? Inet4Address ?: continue
            val prefix = la.prefixLength
            if (prefix !in 8..30) continue
            val ip = a.address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
            val bc = ip or (-1 ushr prefix)
            out += InetAddress.getByAddress(byteArrayOf((bc ushr 24).toByte(), (bc ushr 16).toByte(), (bc ushr 8).toByte(), bc.toByte()))
        }
        return out
    }

    // ------------------------------------------------------------ cabo pelo adb

    private fun probeAdb() {
        if (probing || !net.ready) return
        probing = true
        bg.execute {
            val sock = Socket()
            val ok = try {
                sock.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), NetProtocol.CABLE_PORT), 300)
                sock.tcpNoDelay = true
                true
            } catch (e: Exception) {
                runCatching { sock.close() }
                false
            }
            main.post {
                probing = false
                val used = ok && net.attachCable(KIND_ADB) { onClosed ->
                    streamTransport(sock.getInputStream(), sock.getOutputStream(), sock::close, onClosed)
                }
                if (ok && !used) runCatching { sock.close() }
            }
        }
    }

    // ------------------------------------------------------------ cabo como acessório USB

    /** O app foi aberto (ou já estava) com o celular no modo acessório USB. */
    fun attachAccessory(acc: UsbAccessory) {
        if (!net.ready) {
            main.postDelayed({ attachAccessory(acc) }, 300)
            return
        }
        if (acc.manufacturer != "Ratatoskr") return
        if (net.cableKindAttached == CABLE_KIND_ACCESSORY) return
        val usb = context.getSystemService(UsbManager::class.java) ?: return
        val pfd: ParcelFileDescriptor = try { usb.openAccessory(acc) } catch (e: Exception) { null } ?: return
        val fd = pfd.fileDescriptor
        net.attachCable(CABLE_KIND_ACCESSORY, replace = true) { onClosed ->
            streamTransport(FileInputStream(fd), FileOutputStream(fd), pfd::close, onClosed)
        }
    }

    fun checkAccessories() {
        if (!net.ready) return
        val usb = context.getSystemService(UsbManager::class.java) ?: return
        val acc = usb.accessoryList?.firstOrNull { it.manufacturer == "Ratatoskr" } ?: return
        if (usb.hasPermission(acc)) {
            attachAccessory(acc)
        } else {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pi = PendingIntent.getBroadcast(context, 0, Intent(ACTION_USB_PERMISSION).setPackage(context.packageName), flags)
            usb.requestPermission(acc, pi)
        }
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_ACCESSORY_DETACHED -> net.detachCable(CABLE_KIND_ACCESSORY)
                ACTION_USB_PERMISSION -> if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) checkAccessories()
            }
        }
    }

    private companion object {
        const val KIND_ADB = "adb"
        const val ACTION_USB_PERMISSION = "app.ratatoskr.USB_PERMISSION"
    }
}
