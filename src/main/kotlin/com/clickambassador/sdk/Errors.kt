package com.clickambassador.sdk

import kotlin.time.Duration

/** The base of everything this SDK throws for a failed call. */
open class ClickAmbassadorException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/** The API could not be reached, or did not answer in time, after the retries that were allowed. */
class ApiConnectionException(
    message: String,
    cause: Throwable? = null,
) : ClickAmbassadorException(message, cause)

/**
 * The API answered with an error: `{ "error": { "code", "message", "details"? } }`. Each code has its own subclass,
 * so a `when` over them can be exhaustive.
 *
 * @property status the HTTP status
 * @property code the `error.code`
 * @property details the fields the API rejected, for `invalid`; empty otherwise
 * @property requestId the request id header of the answer when there is one, for support
 * @property retryAfter how long the API asked to wait (Retry-After), when it said
 */
sealed class ApiException(
    val status: Int,
    val code: String,
    message: String,
    val details: List<Detail>,
    val requestId: String?,
    val retryAfter: Duration?,
) : ClickAmbassadorException(message) {
    /** One problem with the input: [path] is the field, such as `name` or `tiers.0.priceCents`. */
    data class Detail(
        val path: String,
        val message: String,
    )

    internal class Fields(
        val status: Int,
        val code: String,
        val message: String,
        val details: List<Detail>,
        val requestId: String?,
        val retryAfter: Duration?,
    )

    internal companion object {
        fun of(f: Fields): ApiException =
            when (f.code) {
                "unauthorized" -> UnauthorizedException(f)
                "forbidden" -> ForbiddenException(f)
                "not_found" -> NotFoundException(f)
                "invalid" -> InvalidRequestException(f)
                "conflict" -> ConflictException(f)
                "rate_limited" -> RateLimitedException(f)
                "unsupported" -> UnsupportedException(f)
                "internal" -> InternalServerException(f)
                else -> UnexpectedApiException(f)
            }

        fun codeOf(status: Int): String =
            when (status) {
                401 -> "unauthorized"
                403 -> "forbidden"
                404 -> "not_found"
                409 -> "conflict"
                422 -> "invalid"
                429 -> "rate_limited"
                501 -> "unsupported"
                else -> if (status >= 500) "internal" else "http_$status"
            }
    }
}

/** `unauthorized` (401): no token, or one that is unknown, revoked or expired. */
class UnauthorizedException internal constructor(
    f: Fields,
) : ApiException(f.status, f.code, f.message, f.details, f.requestId, f.retryAfter)

/** `forbidden` (403): missing scope, wrong audience, role too low, or the daily spending cap is reached. */
class ForbiddenException internal constructor(
    f: Fields,
) : ApiException(f.status, f.code, f.message, f.details, f.requestId, f.retryAfter)

/** `not_found` (404): no such thing, or it belongs to another organization or creator. */
class NotFoundException internal constructor(
    f: Fields,
) : ApiException(f.status, f.code, f.message, f.details, f.requestId, f.retryAfter)

/** `invalid` (422): the input fails its schema ([details] names the fields) or the domain rejects it. */
class InvalidRequestException internal constructor(
    f: Fields,
) : ApiException(f.status, f.code, f.message, f.details, f.requestId, f.retryAfter)

/** `conflict` (409): the state does not allow it, or an Idempotency-Key was reused for another request. */
class ConflictException internal constructor(
    f: Fields,
) : ApiException(f.status, f.code, f.message, f.details, f.requestId, f.retryAfter)

/** `rate_limited` (429): too many requests this minute; [retryAfter] says how long to wait. */
class RateLimitedException internal constructor(
    f: Fields,
) : ApiException(f.status, f.code, f.message, f.details, f.requestId, f.retryAfter)

/** `unsupported` (501): the platform cannot do this. Never answered with invented data. */
class UnsupportedException internal constructor(
    f: Fields,
) : ApiException(f.status, f.code, f.message, f.details, f.requestId, f.retryAfter)

/** `internal` (5xx): a fault on the API's side. */
class InternalServerException internal constructor(
    f: Fields,
) : ApiException(f.status, f.code, f.message, f.details, f.requestId, f.retryAfter)

/** An error with a code this version of the SDK does not know. */
class UnexpectedApiException internal constructor(
    f: Fields,
) : ApiException(f.status, f.code, f.message, f.details, f.requestId, f.retryAfter)
