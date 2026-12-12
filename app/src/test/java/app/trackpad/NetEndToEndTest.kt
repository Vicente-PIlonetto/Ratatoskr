package app.trackpad

import app.trackpad.core.hid.HidReports
import app.trackpad.core.hid.KeyCodes
import app.trackpad.core.hid.KeyCombo
import app.trackpad.core.net.NetClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Conversa com o linux/trackpad-helper de verdade, em --dry-run (sem uinput). */
class NetEndToEndTest {
    private val helper = File("../linux/trackpad-helper").absoluteFile
    private val processes = mutableListOf<Process>()
    private val output = Collections.synchronizedList(mutableListOf<String>())
    private val localhost: InetAddress = InetAddress.getByName("127.0.0.1")

    private fun freePort() = DatagramSocket(0).use { it.localPort }

    private fun start(vararg args: String): Process {
        val p = ProcessBuilder(listOf("python3", "-I", helper.path) + args).redirectErrorStream(true).start()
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

    @After
    fun tearDown() = processes.forEach { it.destroy() }

    @Test
    fun `pareia, conecta, envia e desconecta`() {
        assumeTrue("python3 e o helper precisam existir", helper.exists() && runCatching {
            ProcessBuilder("python3", "--version").start().waitFor() == 0
        }.getOrDefault(false))

        val config = Files.createTempDirectory("tp").resolve("config.json").toString()
        val pairPort = freePort()
        val dataPort = freePort()

        var code = ""
        var key: ByteArray? = null
        var announced = ""
        val paired = CountDownLatch(1)
        val connected = CountDownLatch(1)
        val pong = CountDownLatch(1)
        lateinit var client: NetClient
        client = NetClient(ByteArray(16) { (it * 7).toByte() }, object : NetClient.Listener {
            override fun onPairCode(code: String, pcName: String) { codeSet(code); client.confirmPairing() }
            private fun codeSet(c: String) { code = c }
            override fun onPaired(pcId: ByteArray, pcName: String, key: ByteArray, address: InetAddress) {
                keySet(key); paired.countDown()
            }
            private fun keySet(k: ByteArray) { key = k }
            override fun onAnnounce(pcId: ByteArray, name: String, address: InetAddress, port: Int) { announced = name }
            override fun onConnected() = connected.countDown()
            override fun onPong(rttMs: Long) = pong.countDown()
        })

        // Pareamento
        val pairing = start("--config", config, "pair", "--port", "$pairPort", "--assume-yes")
        Thread.sleep(300)
        client.startPairing(localhost, "Celular de teste", pairPort)
        assertTrue("pareou", paired.await(10, TimeUnit.SECONDS))
        assertTrue(pairing.waitFor(10, TimeUnit.SECONDS))
        assertEquals(0, pairing.exitValue())
        assertTrue("o computador mostrou o mesmo código: $output",
            output.any { it.replace(" ", "").contains("Código:$code") })

        // Serviço
        start("--config", config, "run", "--port", "$dataPort", "--dry-run")
        assertTrue(waitFor { output.any { it.startsWith("Escutando") } })
        client.discover(listOf(localhost), dataPort)
        assertTrue(waitFor { announced.isNotEmpty() })

        client.connect(localhost, dataPort, key!!)
        assertTrue("conectou", connected.await(5, TimeUnit.SECONDS))

        client.sendReports(listOf(HidReports.mouse(1, 5, -3, 2, 0)), important = true)
        assertTrue(waitFor { output.any { it.contains("código=272 valor=1") } }) // BTN_LEFT
        assertTrue(output.any { it.contains("código=0 valor=5") })              // REL_X
        assertTrue(output.any { it.contains("código=1 valor=-3") })             // REL_Y
        assertTrue(output.any { it.contains("código=11 valor=20") })            // REL_WHEEL_HI_RES

        KeyCombo(KeyCodes.MOD_GUI, KeyCodes.TAB).reports().forEach { client.sendReports(listOf(it), true) }
        assertTrue(waitFor { output.any { it.contains("código=125 valor=1") } }) // KEY_LEFTMETA
        assertTrue(waitFor { output.any { it.contains("código=15 valor=0") } })  // KEY_TAB solto

        client.ping(0, ByteArray(8))
        assertTrue("pong", pong.await(3, TimeUnit.SECONDS))
        assertTrue(waitFor { output.any { it.contains("código=272 valor=0") } }) // o ping solta o botão

        client.disconnect()
        assertTrue(waitFor { output.any { it.contains("desconectou") } })
        client.close()
    }
}
