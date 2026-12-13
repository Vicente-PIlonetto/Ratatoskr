package app.ratatoskr

import app.ratatoskr.core.hid.HidReports
import app.ratatoskr.core.hid.KeyCodes
import app.ratatoskr.core.hid.KeyCombo
import app.ratatoskr.core.net.Endpoint
import app.ratatoskr.core.net.NetClient
import app.ratatoskr.core.net.NetProtocol
import app.ratatoskr.core.net.UdpTransport
import app.ratatoskr.core.net.streamTransport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Conversa com o serviço do Linux de verdade (linux/ratatoskr, em --dry-run, sem uinput). */
class NetEndToEndTest {
    private val linuxDir = File("../linux").absoluteFile
    private val processes = mutableListOf<Process>()
    private val output = Collections.synchronizedList(mutableListOf<String>())
    private val localhost: InetAddress = InetAddress.getByName("127.0.0.1")
    private val phoneId = ByteArray(16) { (it * 7).toByte() }

    private fun freeUdpPort() = DatagramSocket(0).use { it.localPort }
    private fun freeTcpPort() = ServerSocket(0).use { it.localPort }

    private fun start(vararg args: String): Process {
        val pb = ProcessBuilder(listOf("python3", "-m", "ratatoskr") + args).redirectErrorStream(true)
        pb.environment()["PYTHONPATH"] = linuxDir.path
        val p = pb.start()
        processes += p
        Thread { p.inputStream.bufferedReader().forEachLine { output += it } }.apply { isDaemon = true }.start()
        return p
    }

    private fun waitFor(timeoutMs: Long = 4000, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return true
            Thread.sleep(20)
        }
        return cond()
    }

    private open inner class Recorder : NetClient.Listener {
        var code = ""
        var key: ByteArray? = null
        var announce: NetProtocol.Announce? = null
        val paired = CountDownLatch(1)
        val connected = CountDownLatch(1)
        val pong = CountDownLatch(1)
        lateinit var client: NetClient
        override fun onPairCode(code: String, pcName: String) { this.code = code; client.confirmPairing() }
        override fun onPaired(pcId: ByteArray, pcName: String, key: ByteArray, from: Endpoint) { this.key = key; paired.countDown() }
        override fun onAnnounce(announce: NetProtocol.Announce, from: Endpoint) { this.announce = announce }
        override fun onConnected() = connected.countDown()
        override fun onPong(rttMs: Long) = pong.countDown()
    }

    @After
    fun tearDown() = processes.forEach { it.destroy() }

    @Test
    fun `wifi e cabo - pareia, conecta, envia e desconecta`() {
        assumeTrue("python3 e linux/ratatoskr precisam existir", File(linuxDir, "ratatoskr/__main__.py").exists() &&
            runCatching { ProcessBuilder("python3", "--version").start().waitFor() == 0 }.getOrDefault(false))

        val config = Files.createTempDirectory("rtk").resolve("config.json").toString()
        val udpPort = freeUdpPort()
        val cablePort = freeTcpPort()
        start("--config", config, "run", "--port", "$udpPort", "--cable-port", "$cablePort",
            "--dry-run", "--auto-accept-pairing", "--no-gui", "--no-usb", "--no-control", "--no-mdns")
        assertTrue(waitFor { output.any { it.startsWith("Listening") } })
        val pc = Endpoint.Udp("127.0.0.1", udpPort)

        // ---------- Wi-Fi (UDP)
        val wifi = Recorder()
        wifi.client = NetClient(phoneId, wifi, UdpTransport())
        wifi.client.discover(listOf(pc))
        assertTrue(waitFor { wifi.announce != null })

        wifi.client.startPairing(pc, "Celular de teste")
        assertTrue("pareou", wifi.paired.await(10, TimeUnit.SECONDS))
        assertTrue("o computador mostrou o mesmo código: $output",
            output.any { it.contains("Code ${wifi.code}") })

        wifi.client.connect(pc, wifi.key!!)
        assertTrue("conectou", wifi.connected.await(5, TimeUnit.SECONDS))

        wifi.client.sendReports(listOf(HidReports.mouse(1, 5, -3, 2, 0)), important = true)
        assertTrue(waitFor { output.any { it.contains("code=272 value=1") } }) // BTN_LEFT
        assertTrue(output.any { it.contains("code=0 value=5") })              // REL_X
        assertTrue(output.any { it.contains("code=1 value=-3") })             // REL_Y
        assertTrue(output.any { it.contains("code=11 value=20") })            // REL_WHEEL_HI_RES

        KeyCombo(KeyCodes.MOD_GUI, KeyCodes.TAB).reports().forEach { wifi.client.sendReports(listOf(it), true) }
        assertTrue(waitFor { output.any { it.contains("code=125 value=1") } }) // KEY_LEFTMETA
        assertTrue(waitFor { output.any { it.contains("code=15 value=0") } })  // KEY_TAB solto

        wifi.client.ping(0, ByteArray(8))
        assertTrue("pong", wifi.pong.await(3, TimeUnit.SECONDS))
        assertTrue(waitFor { output.any { it.contains("code=272 value=0") } }) // o ping solta o botão
        wifi.client.disconnect()
        assertTrue(waitFor { output.any { it.contains("Celular de teste disconnected.") } })

        // ---------- Cabo (TCP local, o que o adb reverse entrega)
        val sock = Socket()
        sock.connect(InetSocketAddress(localhost, cablePort), 2000)
        val closed = CountDownLatch(1)
        val cable = Recorder()
        cable.client = NetClient(phoneId, cable, streamTransport(sock.getInputStream(), sock.getOutputStream(), sock::close) { closed.countDown() })
        cable.client.discover(listOf(Endpoint.Cable))
        assertTrue(waitFor { cable.announce != null })
        assertEquals(wifi.announce!!.pcId.toList(), cable.announce!!.pcId.toList())

        cable.client.connect(Endpoint.Cable, wifi.key!!)
        assertTrue("conectou pelo cabo", cable.connected.await(5, TimeUnit.SECONDS))
        assertTrue(waitFor { output.any { it.contains("connected via cable (adb)") } })
        cable.client.sendReports(listOf(HidReports.mouse(0, 42, 0, 0, 0)), important = false)
        assertTrue(waitFor { output.any { it.contains("code=0 value=42") } })

        sock.close()
        assertTrue(waitFor { output.any { it.contains("cable disconnected") } })
        wifi.client.close()
    }
}
