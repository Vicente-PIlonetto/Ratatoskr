package app.ratatoskr.core.net

import app.ratatoskr.core.hid.HidDescriptor
import app.ratatoskr.core.hid.HidReport
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Por que o pareamento falhou; a interface escolhe o texto. */
enum class PairFailure { NO_REPLY, NOT_CONFIRMED, REJECTED }

/**
 * Cliente do protocolo do Ratatoskr sobre um transporte (UDP ou cabo), sem dependências do
 * Android. Os envios acontecem numa thread própria, exceto [sendReports], que já vem da
 * thread de envio de relatórios.
 */
class NetClient(
    private val phoneId: ByteArray,
    private val listener: Listener,
    private val transport: PacketTransport = UdpTransport(),
) {

    interface Listener {
        fun onAnnounce(announce: NetProtocol.Announce, from: Endpoint) {}
        fun onPairCode(code: String, pcName: String) {}
        fun onPaired(pcId: ByteArray, pcName: String, key: ByteArray, from: Endpoint) {}
        fun onPairFailed(reason: PairFailure) {}
        fun onConnected() {}
        fun onConnectFailed() {}
        fun onPong(rttMs: Long) {}
    }

    private val random = SecureRandom()
    private val io = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "net-io").apply { isDaemon = true } }
    private val seq = AtomicLong(System.currentTimeMillis())
    private val lock = Any()

    // Pareamento
    private var pairTarget: Endpoint? = null
    private var pairPriv: BigInteger? = null
    private var pairPub: BigInteger? = null
    private var pairKey: ByteArray? = null
    private var pairPcName = ""
    private var pairTask: ScheduledFuture<*>? = null
    private var pairDeadline = 0L

    // Sessão
    @Volatile private var target: Endpoint? = null
    @Volatile private var key: ByteArray? = null
    @Volatile private var session: ByteArray? = null
    private var helloNonce: ByteArray? = null
    private var helloTask: ScheduledFuture<*>? = null
    private var lastPingSeq = 0L
    private var lastPingTime = 0L

    val connected: Boolean get() = session != null

    init {
        Thread({ transport.receiveLoop(::handleSafe) }, "net-rx").apply { isDaemon = true }.start()
    }

    // ------------------------------------------------------------ descoberta

    fun discover(targets: Collection<Endpoint>) {
        val packet = NetProtocol.discover(phoneId)
        io.execute { targets.forEach { transport.send(packet, it) } }
    }

    // ------------------------------------------------------------ pareamento

    fun startPairing(to: Endpoint, phoneName: String, timeoutMs: Long = 120_000) = synchronized(lock) {
        cancelPairingLocked()
        val priv = NetCrypto.newPrivate(random)
        val pub = NetCrypto.publicKey(priv)
        pairPriv = priv; pairPub = pub
        pairTarget = to
        pairDeadline = System.currentTimeMillis() + timeoutMs
        val hello = NetProtocol.pairHello(phoneId, pub, phoneName)
        pairTask = io.scheduleWithFixedDelay({
            if (System.currentTimeMillis() > pairDeadline) {
                cancelPairing()
                listener.onPairFailed(PairFailure.NO_REPLY)
            } else {
                pairTarget?.let { transport.send(hello, it) }
            }
        }, 0, 1, TimeUnit.SECONDS)
    }

    /** A pessoa conferiu o código: confirma para o computador. */
    fun confirmPairing() = synchronized(lock) {
        val k = pairKey ?: return
        val dest = pairTarget ?: return
        pairTask?.cancel(false)
        pairDeadline = System.currentTimeMillis() + 120_000
        val confirm = NetProtocol.pairConfirm(phoneId, k)
        pairTask = io.scheduleWithFixedDelay({
            if (System.currentTimeMillis() > pairDeadline) {
                cancelPairing()
                listener.onPairFailed(PairFailure.NOT_CONFIRMED)
            } else {
                transport.send(confirm, dest)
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
    fun connect(to: Endpoint, key: ByteArray, attempts: Int = 5) = synchronized(lock) {
        helloTask?.cancel(false)
        session = null
        this.key = key
        target = to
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
            transport.send(NetProtocol.hello(phoneId, seq.getAndIncrement(), nonce, HidDescriptor.WHEEL_MULTIPLIER, key), t)
        }, 0, 1, TimeUnit.SECONDS)
    }

    /** Envia relatórios; com [important], manda o pacote duas vezes (botões e teclas). */
    fun sendReports(reports: List<HidReport>, important: Boolean): Boolean {
        val s = session ?: return false
        val k = key ?: return false
        val t = target ?: return false
        val packet = NetProtocol.data(phoneId, seq.getAndIncrement(), s, reports, k)
        val ok = transport.send(packet, t)
        // No cabo não há perda de pacote: não precisa duplicar.
        if (important && t is Endpoint.Udp) transport.send(packet, t)
        return ok
    }

    fun ping(buttons: Int, keyboard: ByteArray) {
        val s = session ?: return
        val k = key ?: return
        val t = target ?: return
        io.execute {
            val n = seq.getAndIncrement()
            synchronized(lock) { lastPingSeq = n; lastPingTime = System.nanoTime() }
            transport.send(NetProtocol.ping(phoneId, n, s, buttons, keyboard, k), t)
        }
    }

    fun disconnect() {
        val s: ByteArray?
        val k: ByteArray?
        val t: Endpoint?
        synchronized(lock) {
            helloTask?.cancel(false)
            s = session; k = key; t = target
            session = null
            target = null
        }
        if (s != null && k != null && t != null) {
            io.execute {
                val bye = NetProtocol.bye(phoneId, seq.getAndIncrement(), s, k)
                transport.send(bye, t)
                if (t is Endpoint.Udp) transport.send(bye, t)
            }
        }
    }

    fun close() {
        disconnect()
        cancelPairing()
        io.schedule({ transport.close() }, 200, TimeUnit.MILLISECONDS)
        io.schedule({ io.shutdown() }, 300, TimeUnit.MILLISECONDS)
    }

    // ------------------------------------------------------------ recepção

    private fun handleSafe(data: ByteArray, from: Endpoint) {
        try {
            handle(data, data.size, from)
        } catch (e: Exception) {
            // Pacote malformado: ignora.
        }
    }

    private fun sameHost(a: Endpoint?, b: Endpoint): Boolean = when {
        a is Endpoint.Cable && b is Endpoint.Cable -> true
        a is Endpoint.Udp && b is Endpoint.Udp -> a.address.address == b.address.address
        else -> false
    }

    private fun handle(data: ByteArray, length: Int, from: Endpoint) {
        when (NetProtocol.peekType(data, length)) {
            NetProtocol.ANNOUNCE -> NetProtocol.parseAnnounce(data, length)?.let { listener.onAnnounce(it, from) }
            NetProtocol.PAIR_REPLY -> {
                val reply = NetProtocol.parsePairReply(data, length) ?: return
                val code: String
                synchronized(lock) {
                    val priv = pairPriv ?: return
                    val pub = pairPub ?: return
                    if (pairKey != null || !sameHost(pairTarget, from)) return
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
            NetProtocol.PAIR_REJECT -> {
                synchronized(lock) {
                    if (!sameHost(pairTarget, from)) return
                    cancelPairingLocked()
                }
                listener.onPairFailed(PairFailure.REJECTED)
            }
            NetProtocol.WELCOME -> {
                val k = key ?: return
                val a = NetProtocol.parseAuthed(data, length, k) ?: return
                synchronized(lock) {
                    val nonce = helloNonce ?: return
                    if (session != null || a.payload.size < 32) return
                    if (!a.payload.copyOf(16).contentEquals(nonce)) return
                    session = a.payload.copyOfRange(16, 32)
                    if (from is Endpoint.Udp) target = from
                    helloTask?.cancel(false)
                }
                listener.onConnected()
            }
            NetProtocol.PONG -> {
                val k = key ?: return
                val s = session ?: return
                val a = NetProtocol.parseAuthed(data, length, k) ?: return
                if (a.payload.size < 24 || !a.payload.copyOf(16).contentEquals(s)) return
                val echo = ByteBuffer.wrap(a.payload, 16, 8).long
                val rtt = synchronized(lock) {
                    if (echo != lastPingSeq) return
                    (System.nanoTime() - lastPingTime) / 1_000_000
                }
                listener.onPong(rtt)
            }
        }
    }
}
