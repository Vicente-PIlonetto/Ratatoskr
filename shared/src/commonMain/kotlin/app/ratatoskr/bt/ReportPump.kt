package app.ratatoskr.bt

import app.ratatoskr.core.boostCurrentThread
import app.ratatoskr.core.engine.TrackpadEngine
import app.ratatoskr.core.hid.HidReport
import app.ratatoskr.core.hid.ReportAggregator
import app.ratatoskr.core.sleepNanos
import app.ratatoskr.core.startThread
import kotlin.concurrent.Volatile
import kotlin.time.TimeSource

/**
 * Thread que, numa taxa fixa, avança a inércia, pega os relatórios do agregador e os
 * entrega ao transporte (Bluetooth, cabo ou Wi-Fi). [sink] devolve quantos falharam.
 */
class ReportPump(
    private val engine: TrackpadEngine,
    private val aggregator: ReportAggregator,
    private val rateHz: () -> Int,
    private val sink: (List<HidReport>) -> Int,
    private val onStats: (sent: Int, failed: Int) -> Unit,
) {
    /** Cada start() ganha um número; uma thread antiga para assim que vê outro número. */
    @Volatile private var generation = 0

    fun start() {
        val gen = ++generation
        startThread("report-pump") { loop(gen) }
    }

    fun stop() {
        generation++
    }

    private fun loop(gen: Int) {
        boostCurrentThread()
        val clock = TimeSource.Monotonic.markNow()
        fun now() = clock.elapsedNow().inWholeNanoseconds
        var last = now()
        var next = last
        var windowStart = last
        var sent = 0
        var failed = 0
        while (generation == gen) {
            val t = now()
            engine.tick((t - last) / 1_000_000f)
            last = t
            val reports = aggregator.nextReports()
            if (reports.isNotEmpty()) {
                val f = try { sink(reports) } catch (e: Exception) { reports.size }
                failed += f
                sent += reports.size - f
            }
            if (t - windowStart >= 1_000_000_000L) {
                onStats(sent, failed)
                sent = 0
                failed = 0
                windowStart = t
            }
            next += 1_000_000_000L / rateHz().coerceIn(30, 250)
            val wait = next - now()
            if (wait > 0) sleepNanos(wait) else next = now()
        }
    }
}
