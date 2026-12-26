package sk.cmeliak.app.system

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class WidgetRefreshCoordinatorTest {

    @Test
    fun rapidBurstCoalescesIntoSingleExecution() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val runCount = AtomicInteger(0)
            val runner = CoalescingAsyncRunner(scope = scope, coalesceDelayMs = 60L) {
                runCount.incrementAndGet()
            }

            repeat(12) {
                runner.request()
            }

            delay(250L)
            assertEquals(1, runCount.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun triggerDuringActiveRunSchedulesSingleFollowUpWithoutCancelling() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val runCount = AtomicInteger(0)
            val firstStarted = CompletableDeferred<Unit>()
            val releaseFirst = CompletableDeferred<Unit>()
            val firstCancelled = AtomicBoolean(false)
            val secondFinished = CompletableDeferred<Unit>()

            val runner = CoalescingAsyncRunner(scope = scope, coalesceDelayMs = 30L) {
                val idx = runCount.incrementAndGet()
                if (idx == 1) {
                    firstStarted.complete(Unit)
                    try {
                        releaseFirst.await()
                    } catch (e: Throwable) {
                        firstCancelled.set(true)
                        throw e
                    }
                } else if (idx == 2) {
                    secondFinished.complete(Unit)
                }
            }

            runner.request()
            firstStarted.await()

            // Multiple triggers arriving during an active execution collapse into one follow-up pass.
            repeat(5) {
                runner.request()
            }
            assertEquals(1, runCount.get())

            releaseFirst.complete(Unit)
            secondFinished.await()
            delay(120L)

            assertTrue("First in-flight execution must not be cancelled", !firstCancelled.get())
            assertEquals(2, runCount.get())
        } finally {
            scope.cancel()
        }
    }
}
