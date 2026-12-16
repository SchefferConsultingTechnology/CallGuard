package com.lsp.callguard.telecom.screening

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs [evaluate] in [scope] and returns its answer, or null when it fails or takes longer than
 * [timeoutMs]; the caller must then allow the call (constitution I).
 *
 * [evaluate] runs in its own coroutine on purpose: a blocked database or file read ignores
 * cancellation, and a plain withTimeout around it would wait for it to finish.
 * [scope] needs a SupervisorJob, or a failure here would cancel it.
 */
internal suspend fun <T : Any> answerInTimeOrNull(
    scope: CoroutineScope,
    timeoutMs: Long,
    onFailure: (Exception?) -> Unit,
    evaluate: suspend () -> T
): T? {
    val evaluation = scope.async { evaluate() }

    return try {
        val answer = withTimeoutOrNull(timeoutMs) { evaluation.await() }
        if (answer == null) {
            evaluation.cancel()
            onFailure(null)
        }
        answer
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onFailure(e)
        null
    }
}
