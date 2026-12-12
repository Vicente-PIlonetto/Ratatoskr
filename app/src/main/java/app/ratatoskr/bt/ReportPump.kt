package app.ratatoskr.bt

import android.os.Process
import app.ratatoskr.core.engine.TrackpadEngine
import app.ratatoskr.core.hid.HidReport
import app.ratatoskr.core.hid.ReportAggregator
import java.util.concurrent.locks.LockSupport

/**
 * Thread que, numa taxa fixa, avança a inércia, pega os relatórios do agregador e os
 * entrega ao transporte (Bluetooth ou Wi-Fi). [sink] devolve quantos falharam.
 */
class ReportPump(
    private val engine: TrackpadEngine,
    private val aggregator: ReportAggregator,
    private val rateHz: () -> Int,
    private val sink: (List<HidReport>) -> Int,
    private val onStats: (sent: Int, failed: Int) -> Unit,
) {
    @Volatile private var running = false
    private var thread: Thread? = null

    fun start() {
        stop()
        running = true
        thread = Thread({ loop() }, "report-pump").also { it.start() }
    }

    fun stop() {
        running = false
        thread = null
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        var last = System.nanoTime()
        var next = last
        var windowStart = last
        var sent = 0
        var failed = 0
        while (running) {
            val now = System.nanoTime()
            engine.tick((now - last) / 1_000_000f)
            last = now
            val reports = aggregator.nextReports()
            if (reports.isNotEmpty()) {
                val f = try { sink(reports) } catch (e: Exception) { reports.size }
                failed += f
                sent += reports.size - f
            }
            if (now - windowStart >= 1_000_000_000L) {
                onStats(sent, failed)
                sent = 0; failed = 0; windowStart = now
            }
            next += 1_000_000_000L / rateHz().coerceIn(30, 250)
            val wait = next - System.nanoTime()
            if (wait > 0) LockSupport.parkNanos(wait) else next = System.nanoTime()
        }
    }
}
