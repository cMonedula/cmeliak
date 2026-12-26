package sk.cmeliak.app.system

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Collapses rapid bursts of async refresh triggers into at most one initial run
 * and one follow-up run if new triggers arrive while a run is already executing.
 * Never cancels an in-flight execution and never blocks callers.
 */
internal class CoalescingAsyncRunner(
    private val scope: CoroutineScope,
    private val coalesceDelayMs: Long = 80L,
    private val task: suspend () -> Unit
) {
    private val lock = Any()
    private var pending = false
    private var runningJob: Job? = null

    fun request() {
        synchronized(lock) {
            pending = true
            if (runningJob?.isActive == true) {
                return
            }
            runningJob = scope.launch {
                drainLoop()
            }
        }
    }

    private suspend fun drainLoop() {
        while (true) {
            if (coalesceDelayMs > 0L) {
                delay(coalesceDelayMs)
            }
            val shouldRun = synchronized(lock) {
                if (pending) {
                    pending = false
                    true
                } else {
                    runningJob = null
                    false
                }
            }
            if (!shouldRun) return
            runCatching { task() }
            val hasMore = synchronized(lock) {
                if (pending) {
                    true
                } else {
                    runningJob = null
                    false
                }
            }
            if (!hasMore) return
        }
    }
}

/**
 * Process-wide background dispatcher and coalescer for AppWidget updates.
 * Guarantees widget rendering, ticket vault reads, and GTFS lookups stay off the main thread.
 */
internal object WidgetRefreshCoordinator {
    internal val ioScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var appContextRef: Context? = null

    private val allWidgetsRunner = CoalescingAsyncRunner(ioScope) {
        val ctx = appContextRef ?: return@CoalescingAsyncRunner
        CmeliakTicketWidget.refreshAllNow(ctx)
    }

    private val favoriteRoutesRunner = CoalescingAsyncRunner(ioScope) {
        val ctx = appContextRef ?: return@CoalescingAsyncRunner
        CmeliakFavoriteRouteWidget.refreshAllNow(ctx)
    }

    private val departureBoardsRunner = CoalescingAsyncRunner(ioScope) {
        val ctx = appContextRef ?: return@CoalescingAsyncRunner
        CmeliakDepartureBoardWidget.refreshAllNow(ctx)
    }

    fun enqueueAll(context: Context) {
        appContextRef = context.applicationContext
        allWidgetsRunner.request()
    }

    fun enqueueFavoriteRoutes(context: Context) {
        appContextRef = context.applicationContext
        favoriteRoutesRunner.request()
    }

    fun enqueueDepartureBoards(context: Context) {
        appContextRef = context.applicationContext
        departureBoardsRunner.request()
    }
}
