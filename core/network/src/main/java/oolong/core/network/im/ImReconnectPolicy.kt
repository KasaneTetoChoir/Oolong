package oolong.core.network.im

import java.io.IOException

/**
 * When to try connecting again: after [maxFailures] failures in a row, not before [pauseMillis]
 * have passed since the last one.
 */
internal class ImReconnectPolicy(
    private val maxFailures: Int = 3,
    private val pauseMillis: Long = 300_000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var failures = 0
    private var lastFailure = 0L

    /** Throws while connecting again has to wait. */
    @Synchronized
    fun check() {
        if (failures < maxFailures) return
        val left = lastFailure + pauseMillis - clock()
        if (left > 0) throw IOException("Connecting paused after $failures failures, ${left / 1000} s left")
        failures = 0
    }

    @Synchronized
    fun failed() {
        failures++
        lastFailure = clock()
    }

    @Synchronized
    fun succeeded() {
        failures = 0
    }
}
