package eu.darken.amply.charging.core

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldNotBeInstanceOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test

class ReadOrNullOnTimeoutTest {

    /** A real `withTimeout` expiry, the exception a stalled Shizuku bind surfaces as. */
    private suspend fun realTimeout(): TimeoutCancellationException = try {
        withTimeout(1) { delay(1_000) }
        error("no timeout")
    } catch (e: TimeoutCancellationException) {
        e
    }

    @Test
    fun `a read that answers is returned as is`() = runTest {
        readOrNullOnTimeout { "value" } shouldBe "value"
    }

    @Test
    fun `a timed-out read is a failed read, reported and returned as null`() = runTest {
        val timeout = realTimeout()
        var reported = false

        readOrNullOnTimeout(onTimeout = { reported = true }) { throw timeout } shouldBe null
        reported shouldBe true
    }

    @Test
    fun `cancelling the coroutine performing the read propagates the cancellation`() = runTest {
        val reading = CompletableDeferred<Unit>()
        var caught: Throwable? = null
        var returned = false

        val worker = launch {
            try {
                readOrNullOnTimeout {
                    reading.complete(Unit)
                    awaitCancellation()
                }
                returned = true
            } catch (e: CancellationException) {
                caught = e
                throw e
            }
        }
        reading.await()
        worker.cancel()
        worker.join()

        worker.isCancelled shouldBe true
        returned shouldBe false
        caught.shouldBeInstanceOf<CancellationException>()
        caught.shouldNotBeInstanceOf<TimeoutCancellationException>()
    }

    @Test
    fun `a timeout surfacing after the worker itself was cancelled is not swallowed`() = runTest {
        val timeout = realTimeout()
        var caught: Throwable? = null
        var returned = false
        var reported = false

        val worker = launch {
            try {
                readOrNullOnTimeout(onTimeout = { reported = true }) {
                    currentCoroutineContext().cancel()
                    throw timeout
                }
                returned = true
            } catch (e: CancellationException) {
                caught = e
                throw e
            }
        }
        worker.join()

        worker.isCancelled shouldBe true
        returned shouldBe false
        reported shouldBe false
        caught.shouldBeInstanceOf<CancellationException>()
        caught.shouldNotBeInstanceOf<TimeoutCancellationException>()
    }
}
