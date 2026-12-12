package app.trackpad.core.net

import app.trackpad.core.hid.HidDescriptor
import app.trackpad.core.hid.HidReport
import java.math.BigInteger
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Cliente UDP do modo Wi-Fi, sem dependências do Android (testável na JVM).
 * Os envios acontecem numa thread própria, nunca na thread que chama
 * (exceto [sendReports], que já vem da thread de envio de relatórios).
 */
class NetClient(private val phoneId: ByteArray, private val listener: Listener) {

    interface Listener {
        fun onAnnounce(pcId: ByteArray, name: String, address: InetAddress, port: Int) {}
        fun onPairCode(code: String, pcName: String) {}
        fun onPaired(pcId: ByteArray, pcName: String, key: ByteArray, address: InetAddress) {}
        fun onPairFailed(reason: String) {}
        fun onConnected() {}
        fun onConnectFailed() {}
        fun onPong(rttMs: Long) {}
    }

    private val random = SecureRandom()
    private val socket = DatagramSocket().apply { broadcast = true }
    private val io = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "net-io").apply { isDaemon = true } }
    private val seq = AtomicLong(1)
    private val lock = Any()

    // Pareamento
    private var pairTarget: InetSocketAddress? = null
    private var pairPriv: BigInteger? = null
    private var pairPub: BigInteger? = null
    private var pairKey: ByteArray? = null
    private var pairPcName = ""
    private var pairTask: ScheduledFuture<*>? = null
    private var pairDeadline = 0L

    // Sessão
    @Volatile private var target: InetSocketAddress? = null
    @Volatile private var key: ByteArray? = null
    @Volatile private var session: ByteArray? = null
    private var helloNonce: ByteArray? = null
    private var helloTask: ScheduledFuture<*>? = null
    private var lastPingSeq = 0L
    private var lastPingTime = 0L

    val connected: Boolean get() = session != null

    init {
        Thread({ receiveLoop() }, "net-rx").apply { isDaemon = true }.start()
    }

    // ------------------------------------------------------------ descoberta

    fun discover(addresses: Collection<InetAddress>, port: Int = NetProtocol.DATA_PORT) {
        val packet = NetProtocol.discover(phoneId)
        io.execute { addresses.forEach { send(packet, InetSocketAddress(it, port)) } }
    }

    // ------------------------------------------------------------ pareamento

    fun startPairing(
        address: InetAddress,
        phoneName: String,
        port: Int = NetProtocol.PAIR_PORT,
        timeoutMs: Long = 120_000,
    ) = synchronized(lock) {
        cancelPairingLocked()
        val priv = NetCrypto.newPrivate(random)
        val pub = NetCrypto.publicKey(priv)
        pairPriv = priv; pairPub = pub
        pairTarget = InetSocketAddress(address, port)
        pairDeadline = System.currentTimeMillis() + timeoutMs
        val hello = NetProtocol.pairHello(phoneId, pub, phoneName)
        pairTask = io.scheduleWithFixedDelay({
            if (System.currentTimeMillis() > pairDeadline) {
                cancelPairing()
                listener.onPairFailed("O computador não respondeu. Rode trackpad-helper pair nele.")
            } else {
                pairTarget?.let { send(hello, it) }
            }
        }, 0, 1, TimeUnit.SECONDS)
    }

    /** A pessoa conferiu o código: confirma para o computador. */
    fun confirmPairing() = synchronized(lock) {
        val k = pairKey ?: return
        val dest = pairTarget ?: return
        pairTask?.cancel(false)
        pairDeadline = System.currentTimeMillis() + 60_000
        val confirm = NetProtocol.pairConfirm(phoneId, k)
        pairTask = io.scheduleWithFixedDelay({
            if (System.currentTimeMillis() > pairDeadline) {
                cancelPairing()
                listener.onPairFailed("O computador não confirmou o código.")
            } else {
                send(confirm, dest)
            }
        }, 0, 1, TimeUnit.SECONDS)
    }

    fun cancelPairing() = synchronized(lock) { cancelPairingLocked() }

    private fun cancelPairingLocked() {
        pairTask?.cancel(false)
        pairTask = null
        pairTarget = null
        pairPriv = null
        pairPub = null
        pairKey = null
    }

    // ------------------------------------------------------------ sessão

    /** Tenta abrir a sessão; chama onConnected ou, depois de [attempts] tentativas, onConnectFailed. */
    fun connect(address: InetAddress, port: Int, key: ByteArray, attempts: Int = 5) = synchronized(lock) {
        helloTask?.cancel(false)
        session = null
        this.key = key
        target = InetSocketAddress(address, port)
        val nonce = ByteArray(16).also(random::nextBytes)
        helloNonce = nonce
        var left = attempts
        helloTask = io.scheduleWithFixedDelay({
            if (session != null) return@scheduleWithFixedDelay
            if (left-- <= 0) {
                synchronized(lock) { helloTask?.cancel(false) }
                listener.onConnectFailed()
                return@scheduleWithFixedDelay
            }
            val t = target ?: return@scheduleWithFixedDelay
            send(NetProtocol.hello(phoneId, seq.getAndIncrement(), nonce, HidDescriptor.WHEEL_MULTIPLIER, key), t)
        }, 0, 1, TimeUnit.SECONDS)
    }

    /** Envia relatórios; com [important], manda o pacote duas vezes (botões e teclas). */
    fun sendReports(reports: List<HidReport>, important: Boolean): Boolean {
        val s = session ?: return false
        val k = key ?: return false
        val t = target ?: return false
        val packet = NetProtocol.data(phoneId, seq.getAndIncrement(), s, reports, k)
        val ok = send(packet, t)
        if (important) send(packet, t)
        return ok
    }

    fun ping(buttons: Int, keyboard: ByteArray) {
        val s = session ?: return
        val k = key ?: return
        val t = target ?: return
        io.execute {
            val n = seq.getAndIncrement()
            synchronized(lock) { lastPingSeq = n; lastPingTime = System.nanoTime() }
            send(NetProtocol.ping(phoneId, n, s, buttons, keyboard, k), t)
        }
    }

    fun disconnect() {
        val s: ByteArray?
        val k: ByteArray?
        val t: InetSocketAddress?
        synchronized(lock) {
            helloTask?.cancel(false)
            s = session; k = key; t = target
            session = null
            target = null
        }
        if (s != null && k != null && t != null) {
            io.execute {
                val bye = NetProtocol.bye(phoneId, seq.getAndIncrement(), s, k)
                send(bye, t); send(bye, t)
            }
        }
    }

    fun close() {
        disconnect()
        cancelPairing()
        io.schedule({ socket.close() }, 300, TimeUnit.MILLISECONDS)
        io.shutdown()
    }

    // ------------------------------------------------------------ rede

    private fun send(data: ByteArray, to: InetSocketAddress): Boolean = try {
        socket.send(DatagramPacket(data, data.size, to))
        true
    } catch (e: Exception) {
        false
    }

    private fun receiveLoop() {
        val buf = ByteArray(2048)
        while (!socket.isClosed) {
            val p = DatagramPacket(buf, buf.size)
            try {
                socket.receive(p)
            } catch (e: SocketException) {
                break
            } catch (e: Exception) {
                continue
            }
            try {
                handle(p.data.copyOf(p.length), p.length, p.address)
            } catch (e: Exception) {
                // Pacote malformado: ignora.
            }
        }
    }

    private fun handle(data: ByteArray, length: Int, from: InetAddress) {
        when (NetProtocol.peekType(data, length)) {
            NetProtocol.ANNOUNCE -> NetProtocol.parseAnnounce(data, length)?.let {
                listener.onAnnounce(it.pcId, it.name, from, it.port)
            }
            NetProtocol.PAIR_REPLY -> {
                val reply = NetProtocol.parsePairReply(data, length) ?: return
                val code: String
                synchronized(lock) {
                    val priv = pairPriv ?: return
                    val pub = pairPub ?: return
                    if (pairKey != null || from != pairTarget?.address) return
                    if (!NetCrypto.isValidPublic(reply.pub)) return
                    val k = NetCrypto.sessionKey(priv, reply.pub, pub, reply.pub)
                    pairKey = k
                    pairPcName = reply.name
                    pairTask?.cancel(false)
                    pairDeadline = System.currentTimeMillis() + 120_000
                    code = NetCrypto.pairCode(k)
                }
                listener.onPairCode(code, reply.name)
            }
            NetProtocol.PAIR_DONE -> {
                val result = synchronized(lock) {
                    val k = pairKey ?: return
                    val pcId = NetProtocol.parsePairDone(data, length, k) ?: return
                    val name = pairPcName
                    cancelPairingLocked()
                    Triple(pcId, name, k)
                }
                listener.onPaired(result.first, result.second, result.third, from)
            }
            NetProtocol.PAIR_REJECT -> synchronized(lock) {
                if (pairTarget?.address != from) return
                cancelPairingLocked()
            }.also { listener.onPairFailed("O pareamento foi recusado no computador.") }
            NetProtocol.WELCOME -> {
                val k = key ?: return
                val a = NetProtocol.parseAuthed(data, length, k) ?: return
                synchronized(lock) {
                    val nonce = helloNonce ?: return
                    if (session != null || a.payload.size < 32) return
                    if (!a.payload.copyOf(16).contentEquals(nonce)) return
                    session = a.payload.copyOfRange(16, 32)
                    target = target?.let { InetSocketAddress(from, it.port) }
                    helloTask?.cancel(false)
                }
                listener.onConnected()
            }
            NetProtocol.PONG -> {
                val k = key ?: return
                val s = session ?: return
                val a = NetProtocol.parseAuthed(data, length, k) ?: return
                if (a.payload.size < 24 || !a.payload.copyOf(16).contentEquals(s)) return
                val echo = java.nio.ByteBuffer.wrap(a.payload, 16, 8).long
                val rtt = synchronized(lock) {
                    if (echo != lastPingSeq) return
                    (System.nanoTime() - lastPingTime) / 1_000_000
                }
                listener.onPong(rtt)
            }
        }
    }
}
