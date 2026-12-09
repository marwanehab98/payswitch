package com.wallet.shortcut

import kotlin.coroutines.cancellation.CancellationException

/**
 * Like [runCatching] but never swallows [CancellationException], so cancelling the caller's
 * scope stops the work instead of being reported as an ordinary failure.
 *
 * This is the app's error boundary for user-triggered work and on-device AI calls: any other
 * failure (including linkage errors from an unsupported AICore) becomes a message, not a crash.
 */
@Suppress("TooGenericExceptionCaught") // Deliberate error boundary; see above.
internal inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }

/**
 * Runs [block] and ignores any failure. For best-effort work such as cleanup, wake-up hints and
 * per-notification guards, where a failure changes nothing for the user.
 *
 * Deliberately not `inline`: [block] cannot suspend, so coroutine cancellation can never be thrown
 * inside it and swallowed here. Callers in loops check cancellation themselves.
 */
@Suppress("TooGenericExceptionCaught")
internal fun ignoringFailures(block: () -> Unit) {
    try {
        block()
    } catch (_: Throwable) {
        // Deliberately ignored; see above.
    }
}
