package com.clickambassador.sdk

import kotlin.time.Duration

/**
 * Options for one call. Anything left unset falls back to the client's setting.
 *
 * @property idempotencyKey the Idempotency-Key of a mutating call. Without it the client generates one per call, so
 *   its own retries are safe; pass your own to make a retry from your side (after a crash, say) safe too.
 * @property dryRun validate and answer as the real call would, changing nothing. Only for operations whose
 *   [Operation.dryRun] is true; others throw IllegalArgumentException before anything is sent.
 * @property timeout the time one attempt may take
 * @property maxRetries how often a failed attempt is repeated; 0 turns retries off
 * @property apiKey a token for this call only, such as a campaign's conversion secret for `conversions.report`
 */
class RequestOptions(
    val idempotencyKey: String? = null,
    val dryRun: Boolean = false,
    val timeout: Duration? = null,
    val maxRetries: Int? = null,
    val apiKey: String? = null,
) {
    companion object {
        /** No options. */
        val Default: RequestOptions = RequestOptions()

        /** Shorthand for a dry run. */
        val DryRun: RequestOptions = RequestOptions(dryRun = true)
    }
}
