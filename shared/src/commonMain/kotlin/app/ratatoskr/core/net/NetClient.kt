package app.ratatoskr.core.net

import app.ratatoskr.core.Lock
import app.ratatoskr.core.epochMillis
import app.ratatoskr.core.hid.HidDescriptor
import app.ratatoskr.core.hid.HidReport
import app.ratatoskr.core.secureRandomBytes
import app.ratatoskr.core.startThread
import app.ratatoskr.core.withLock
import com.ionspin.kotlin.bignum.integer.BigInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Por que o pareamento falhou; a interface escolhe o texto. */
enum class PairFailure { NO_REPLY, NOT_CONFIRMED, REJECTED }

/**
 * Cliente do protocolo do Ratatoskr sobre um transporte (UDP ou cabo), sem dependências de
 * plataforma. Os envios acontecem numa fila própria, exceto [sendReports], que já vem da
 * thread de envio de relatórios.
 */
class NetClient(
    private val phoneId: ByteArray,
    private val listener: Listener,
    private val transport: PacketTransport,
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

    @OptIn(ExperimentalCoroutinesApi::class)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val lock = Lock()
    private var seqCounter = epochMillis()

    private fun nextSeq(): Long = lock.withLock { seqCounter++ }

    // Pareamento
    private var pairTarget: Endpoint? = null
    private var pairPriv: BigInteger? = null
    private var pairPub: BigInteger? = null
    private var pairKey: ByteArray? = null
    private var pairPcName = ""
    private var pairJob: Job? = null
    private var pairDeadline = 0L

    // Sessão
    @Volatile private var target: Endpoint? = null
    @Volatile private var key: ByteArray? = null
    @Volatile private var session: ByteArray? = null
    private var helloNonce: ByteArray? = null
    private var helloJob: Job? = null
    private var lastPingSeq = 0L
    private var lastPingTime: TimeMark? = null

    val connected: Boolean get() = session != null

    init {
        startThread("net-rx") { transport.receiveLoop(::handleSafe) }
    }

    /** Repete [action] a cada segundo até ser cancelado. */
    private fun every(action: suspend () -> Unit): Job = io.launch {
        while (isActive) {
            action()
            delay(1000)
        }
    }

    // ------------------------------------------------------------ descoberta

    fun discover(targets: Collection<Endpoint>) {
        val packet = NetProtocol.discover(phoneId)
        io.launch { targets.forEach { transport.send(packet, it) } }
    }

    // ------------------------------------------------------------ pareamento

    fun startPairing(to: Endpoint, phoneName: String, timeoutMs: Long = 120_000) = lock.withLock {
        cancelPairingLocked()
        pairTarget = to
        pairDeadline = epochMillis() + timeoutMs
        pairJob = io.launch {
            // A conta de 2048 bits fica fora da thread de quem chamou.
            val priv = NetCrypto.newPrivate()
            val pub = NetCrypto.publicKey(priv)
            val hello = NetProtocol.pairHello(phoneId, pub, phoneName)
            lock.withLock {
                if (pairTarget !== to) return@launch
                pairPriv = priv
                pairPub = pub
            }
            while (isActive) {
                if (epochMillis() > pairDeadline) {
                    cancelPairing()
                    listener.onPairFailed(PairFailure.NO_REPLY)
                    return@launch
                }
                pairTarget?.let { transport.send(hello, it) }
                delay(1000)
            }
        }
    }

    /** A pessoa conferiu o código: confirma para o computador. */
    fun confirmPairing() = lock.withLock {
        val k = pairKey ?: return
        val dest = pairTarget ?: return
        pairJob?.cancel()
        pairDeadline = epochMillis() + 120_000
        val confirm = NetProtocol.pairConfirm(phoneId, k)
        pairJob = every {
            if (epochMillis() > pairDeadline) {
                cancelPairing()
                listener.onPairFailed(PairFailure.NOT_CONFIRMED)
            } else {
                transport.send(confirm, dest)
            }
        }
    }

    fun cancelPairing() = lock.withLock { cancelPairingLocked() }

    private fun cancelPairingLocked() {
        pairJob?.cancel()
        pairJob = null
        pairTarget = null
        pairPriv = null
        pairPub = null
        pairKey = null
    }

    // ------------------------------------------------------------ sessão

    /** Tenta abrir a sessão; chama onConnected ou, depois de [attempts] tentativas, onConnectFailed. */
    fun connect(to: Endpoint, key: ByteArray, attempts: Int = 5) = lock.withLock {
        helloJob?.cancel()
        session = null
        this.key = key
        target = to
        val nonce = secureRandomBytes(16)
        helloNonce = nonce
        var left = attempts
        helloJob = every {
            if (session != null) return@every
            if (left-- <= 0) {
                lock.withLock { helloJob?.cancel() }
                listener.onConnectFailed()
                return@every
            }
            val t = target ?: return@every
            transport.send(NetProtocol.hello(phoneId, nextSeq(), nonce, HidDescriptor.WHEEL_MULTIPLIER, key), t)
        }
    }

    /** Envia relatórios; com [important], manda o pacote duas vezes (botões e teclas). */
    fun sendReports(reports: List<HidReport>, important: Boolean): Boolean {
        val s = session ?: return false
        val k = key ?: return false
        val t = target ?: return false
        val packet = NetProtocol.data(phoneId, nextSeq(), s, reports, k)
        val ok = transport.send(packet, t)
        // No cabo não há perda de pacote: não precisa duplicar.
        if (important && t is Endpoint.Udp) transport.send(packet, t)
        return ok
    }

    fun ping(buttons: Int, keyboard: ByteArray) {
        val s = session ?: return
        val k = key ?: return
        val t = target ?: return
        io.launch {
            val n = nextSeq()
            lock.withLock {
                lastPingSeq = n
                lastPingTime = TimeSource.Monotonic.markNow()
            }
            transport.send(NetProtocol.ping(phoneId, n, s, buttons, keyboard, k), t)
        }
    }

    fun disconnect() {
        val (s, k, t) = lock.withLock {
            helloJob?.cancel()
            val snapshot = Triple(session, key, target)
            session = null
            target = null
            snapshot
        }
        if (s != null && k != null && t != null) {
            io.launch {
                val bye = NetProtocol.bye(phoneId, nextSeq(), s, k)
                transport.send(bye, t)
                if (t is Endpoint.Udp) transport.send(bye, t)
            }
        }
    }

    fun close() {
        disconnect()
        cancelPairing()
        io.launch {
            delay(200)
            transport.close()
            io.cancel()
        }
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
        a is Endpoint.Udp && b is Endpoint.Udp -> a.host == b.host
        else -> false
    }

    private fun handle(data: ByteArray, length: Int, from: Endpoint) {
        when (NetProtocol.peekType(data, length)) {
            NetProtocol.ANNOUNCE -> NetProtocol.parseAnnounce(data, length)?.let { listener.onAnnounce(it, from) }
            NetProtocol.PAIR_REPLY -> {
                val reply = NetProtocol.parsePairReply(data, length) ?: return
                val code = lock.withLock {
                    val priv = pairPriv ?: return
                    val pub = pairPub ?: return
                    if (pairKey != null || !sameHost(pairTarget, from)) return
                    if (!NetCrypto.isValidPublic(reply.pub)) return
                    val k = NetCrypto.sessionKey(priv, reply.pub, pub, reply.pub)
                    pairKey = k
                    pairPcName = reply.name
                    pairJob?.cancel()
                    pairDeadline = epochMillis() + 120_000
                    NetCrypto.pairCode(k)
                }
                listener.onPairCode(code, reply.name)
            }
            NetProtocol.PAIR_DONE -> {
                val result = lock.withLock {
                    val k = pairKey ?: return
                    val pcId = NetProtocol.parsePairDone(data, length, k) ?: return
                    val name = pairPcName
                    cancelPairingLocked()
                    Triple(pcId, name, k)
                }
                listener.onPaired(result.first, result.second, result.third, from)
            }
            NetProtocol.PAIR_REJECT -> {
                lock.withLock {
                    if (!sameHost(pairTarget, from)) return
                    cancelPairingLocked()
                }
                listener.onPairFailed(PairFailure.REJECTED)
            }
            NetProtocol.WELCOME -> {
                val k = key ?: return
                val a = NetProtocol.parseAuthed(data, length, k) ?: return
                lock.withLock {
                    val nonce = helloNonce ?: return
                    if (session != null || a.payload.size < 32) return
                    if (!a.payload.copyOf(16).contentEquals(nonce)) return
                    session = a.payload.copyOfRange(16, 32)
                    if (from is Endpoint.Udp) target = from
                    helloJob?.cancel()
                }
                listener.onConnected()
            }
            NetProtocol.PONG -> {
                val k = key ?: return
                val s = session ?: return
                val a = NetProtocol.parseAuthed(data, length, k) ?: return
                if (a.payload.size < 24 || !a.payload.copyOf(16).contentEquals(s)) return
                val echo = readLong(a.payload, 16)
                val rtt = lock.withLock {
                    if (echo != lastPingSeq) return
                    lastPingTime?.elapsedNow()?.inWholeMilliseconds ?: return
                }
                listener.onPong(rtt)
            }
        }
    }
}
