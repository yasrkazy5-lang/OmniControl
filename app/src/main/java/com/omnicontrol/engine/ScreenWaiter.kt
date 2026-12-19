package com.omnicontrol.engine

/**
 * Polls the screen until a condition holds or the timeout expires.
 *
 * This replaces fixed multi-second sleeps: it returns as soon as the expected
 * change/element appears, and it never polls more often than [minPollIntervalMs].
 */
data class WaitResult(
    val satisfied: Boolean,
    val elapsedMs: Long,
    val reason: String,
    val snapshot: ScreenSnapshot? = null
)

class ScreenWaiter(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) }
) {
    fun awaitChange(
        before: ScreenSnapshot,
        timeoutMs: Long,
        pollIntervalMs: Long = 80,
        poll: () -> ScreenSnapshot?
    ): WaitResult {
        val started = clock()
        val timeout = timeoutMs.coerceIn(200L, 30_000L)
        val interval = pollIntervalMs.coerceIn(25L, 1000L)
        var last: ScreenSnapshot? = null
        while (true) {
            last = poll()
            if (last != null && ScreenDiff.compare(before, last).changed) {
                return WaitResult(true, clock() - started, "screen changed", last)
            }
            if (clock() - started >= timeout) {
                return WaitResult(false, clock() - started, "timeout waiting for screen change", last)
            }
            sleeper(interval)
        }
    }

    fun awaitElement(
        label: String,
        exact: Boolean = false,
        requireClickable: Boolean = false,
        timeoutMs: Long,
        pollIntervalMs: Long = 80,
        poll: () -> ScreenSnapshot?
    ): WaitResult {
        val started = clock()
        val timeout = timeoutMs.coerceIn(200L, 30_000L)
        val interval = pollIntervalMs.coerceIn(25L, 1000L)
        var last: ScreenSnapshot? = null
        while (true) {
            last = poll()
            if (last?.findElement(label, exact, requireClickable) != null) {
                return WaitResult(true, clock() - started, "element visible", last)
            }
            if (clock() - started >= timeout) {
                return WaitResult(false, clock() - started, "timeout waiting for element '$label'", last)
            }
            sleeper(interval)
        }
    }

    fun awaitGone(
        label: String,
        exact: Boolean = false,
        timeoutMs: Long,
        pollIntervalMs: Long = 80,
        poll: () -> ScreenSnapshot?
    ): WaitResult {
        val started = clock()
        val timeout = timeoutMs.coerceIn(200L, 30_000L)
        val interval = pollIntervalMs.coerceIn(25L, 1000L)
        var last: ScreenSnapshot? = null
        while (true) {
            last = poll()
            if (last != null && last.findElement(label, exact) == null) {
                return WaitResult(true, clock() - started, "element gone", last)
            }
            if (clock() - started >= timeout) {
                return WaitResult(false, clock() - started, "timeout waiting for '$label' to disappear", last)
            }
            sleeper(interval)
        }
    }
}
