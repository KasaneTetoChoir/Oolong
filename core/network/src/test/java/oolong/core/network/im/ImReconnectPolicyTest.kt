package oolong.core.network.im

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertFailsWith

class ImReconnectPolicyTest {
    private var now = 0L
    private val policy = ImReconnectPolicy(maxFailures = 3, pauseMillis = 300_000, clock = { now })

    @Test
    fun `pauses after three failures in a row until the pause has passed`() {
        repeat(3) {
            policy.check()
            policy.failed()
        }

        now += 299_000
        assertFailsWith<IOException> { policy.check() }
        now += 1_000
        policy.check()
    }

    @Test
    fun `a success clears the failures`() {
        repeat(2) { policy.failed() }
        policy.succeeded()
        policy.failed()

        policy.check()
    }
}
