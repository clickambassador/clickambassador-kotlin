package com.clickambassador.sdk

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/**
 * Sends requests: authentication, idempotency keys, retries, error mapping and decoding. The generated resource
 * classes call it; applications use [ClickAmbassador].
 */
class Transport internal constructor(
    private val apiKey: String?,
    baseUrl: String,
    timeout: Duration,
    private val maxRetries: Int,
    httpClient: OkHttpClient,
    strict: Boolean,
    private val sleep: suspend (Long) -> Unit,
) {
    private val baseUrl = baseUrl.trimEnd('/')
    private val http = httpClient.newBuilder().callTimeout(timeout.toJavaDuration()).build()

    // New response fields must not break released clients; tests turn strictness on to check the models.
    private val json =
        Json {
            ignoreUnknownKeys = !strict
            explicitNulls = false
        }

    private class Answer(
        val status: Int,
        val text: String,
        val header: (String) -> String?,
    )

    /** Runs an operation and decodes its answer. */
    suspend fun <T> execute(
        op: Operation<T>,
        pathArgs: List<String>,
        params: Params?,
        options: RequestOptions,
    ): T {
        params?.check()
        return execute(op, pathArgs, params?.queryFields.orEmpty(), params?.bodyJson(), options)
    }

    internal suspend fun <T> execute(
        op: Operation<T>,
        pathArgs: List<String>,
        query: Map<String, JsonElement>,
        body: JsonElement?,
        options: RequestOptions,
    ): T {
        val tree = parse(send(op, pathArgs, query, body, options, "application/json"))
        val value = if (op.unwrap) (tree as? JsonObject)?.get("data") ?: JsonNull else tree
        try {
            return json.decodeFromJsonElement(op.serializer, value)
        } catch (e: SerializationException) {
            throw ApiConnectionException("The answer of ${op.id} could not be decoded: ${e.message}", e)
        }
    }

    /** Runs an operation that can answer as CSV and returns the text. */
    suspend fun executeCsv(
        op: Operation<*>,
        pathArgs: List<String>,
        params: Params?,
        options: RequestOptions,
    ): String {
        require(op.csv) { "${op.id} has no CSV form" }
        return send(op, pathArgs, params?.queryFields.orEmpty(), null, options, "text/csv")
    }

    /** Every item of a paged list, fetching the following pages as the flow is collected. */
    fun <T, P : Paged<T>> paginate(
        op: Operation<P>,
        pathArgs: List<String>,
        params: Params?,
        options: RequestOptions,
    ): Flow<T> {
        val pageParam = requireNotNull(op.pageParam) { "${op.id} is not a paged list" }
        return flow {
            params?.check()
            val query = LinkedHashMap(params?.queryFields.orEmpty())
            val byOffset = pageParam == "offset"
            while (true) {
                val page = execute(op, pathArgs, query, null, options)
                page.data.forEach { emit(it) }
                val info = page.pagination
                val current = query[pageParam]?.jsonPrimitive?.longOrNull ?: if (byOffset) 0 else 1
                val seen = (info.offset ?: if (byOffset) current else 0) + page.data.size
                if (page.data.isEmpty() || info.hasMore == false || (info.total != null && seen >= info.total)) break
                query[pageParam] = JsonPrimitive(if (byOffset) seen else current + 1)
            }
        }
    }

    /** The escape hatch: one flat map of path, query and body fields, and the whole JSON answer. */
    internal suspend fun request(
        op: Operation<*>,
        params: Map<String, Any?>,
        options: RequestOptions,
    ): JsonElement {
        val split = Split(op, params)
        return parse(send(op, split.path, split.query, split.body, options, "application/json"))
    }

    internal suspend fun <T> requestTyped(
        op: Operation<T>,
        params: Map<String, Any?>,
        options: RequestOptions,
    ): T {
        val split = Split(op, params)
        return execute(op, split.path, split.query, split.body, options)
    }

    private class Split(
        op: Operation<*>,
        params: Map<String, Any?>,
    ) {
        val path: List<String>
        val query: Map<String, JsonElement>
        val body: JsonElement?

        init {
            val rest = LinkedHashMap(params)
            path =
                op.pathParams.map { name ->
                    rest.remove(name)?.toString() ?: throw IllegalArgumentException("${op.id} needs $name")
                }
            query = op.queryParams.filter { it in rest }.associateWith { toJson(rest.remove(it)) }
            require(op.hasBody || rest.isEmpty()) { "${op.id} takes no ${rest.keys.joinToString()}" }
            body = if (op.hasBody) toJson(rest) else null
        }
    }

    private fun parse(text: String): JsonElement =
        try {
            json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            throw ApiConnectionException("The API answered with something that is not JSON", e)
        }

    private suspend fun send(
        op: Operation<*>,
        pathArgs: List<String>,
        query: Map<String, JsonElement>,
        body: JsonElement?,
        options: RequestOptions,
        accept: String,
    ): String {
        require(!options.dryRun || op.dryRun) { "${op.id} does not support a dry run" }
        val key = options.apiKey ?: apiKey
        check(key != null || op.public) {
            "${op.id} needs an API token: pass apiKey to ClickAmbassador(...) or set CLICKAMBASSADOR_API_KEY"
        }
        val idempotencyKey = if (op.mutates) options.idempotencyKey ?: UUID.randomUUID().toString() else null

        val request =
            Request
                .Builder()
                .url(url(op, pathArgs, query, options.dryRun))
                .header("User-Agent", USER_AGENT)
                .header("Accept", accept)
                .apply {
                    key?.let { header("Authorization", "Bearer $it") }
                    idempotencyKey?.let { header("Idempotency-Key", it) }
                    val payload = if (op.hasBody) (body ?: JsonObject(emptyMap())).toString().toRequestBody(JSON) else null
                    // OkHttp wants a body on POST, PUT and PATCH even when the operation has none.
                    method(op.method, payload ?: if (op.method in BODY_METHODS) "".toRequestBody(null) else null)
                }.build()
        val client =
            options.timeout?.let { http.newBuilder().callTimeout(it.toJavaDuration()).build() } ?: http

        // A repeat is safe only when the call changes nothing, lands on the same state, or carries a key.
        val repeatable = !op.mutates || op.idempotent || idempotencyKey != null
        val retries = if (repeatable) options.maxRetries ?: maxRetries else 0
        var attempt = 0
        while (true) {
            val answer =
                try {
                    client.newCall(request).await()
                } catch (e: IOException) {
                    if (attempt < retries) {
                        sleep(backoff(attempt++))
                        continue
                    }
                    throw ApiConnectionException("Could not reach $baseUrl: $e", e)
                }
            if (answer.status < 400) return answer.text
            val retryAfter =
                answer
                    .header("Retry-After")
                    ?.trim()
                    ?.toLongOrNull()
                    ?.coerceAtLeast(0)
                    ?.seconds
            if (attempt < retries && (answer.status == 429 || (answer.status >= 500 && answer.status != 501))) {
                sleep(retryAfter?.inWholeMilliseconds?.coerceAtMost(RETRY_AFTER_MAX_MILLIS) ?: backoff(attempt))
                attempt++
                continue
            }
            throw error(answer, retryAfter)
        }
    }

    private fun url(
        op: Operation<*>,
        pathArgs: List<String>,
        query: Map<String, JsonElement>,
        dryRun: Boolean,
    ): okhttp3.HttpUrl {
        require(pathArgs.size == op.pathParams.size) { "${op.id} needs ${op.pathParams.joinToString()}" }
        val builder = baseUrl.toHttpUrl().newBuilder()
        op.path.trim('/').split('/').forEach { segment ->
            val index = op.pathParams.indexOf(segment.removeSurrounding("{", "}"))
            if (segment.startsWith("{") && index >= 0) {
                require(pathArgs[index].isNotEmpty()) { "${op.id} needs ${op.pathParams[index]}" }
                builder.addPathSegment(pathArgs[index])
            } else {
                builder.addPathSegment(segment)
            }
        }
        query.forEach { (name, value) ->
            if (value is JsonPrimitive && value !is JsonNull) builder.addQueryParameter(name, value.content)
        }
        if (dryRun) builder.addQueryParameter("dry_run", "true")
        return builder.build()
    }

    private fun error(
        answer: Answer,
        retryAfter: Duration?,
    ): ApiException {
        // Not the API's envelope (a proxy's page, say): the status decides.
        val error =
            runCatching { json.parseToJsonElement(answer.text).jsonObject["error"] as? JsonObject }.getOrNull()
        val details =
            (error?.get("details") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map {
                ApiException.Detail(it.text("path").orEmpty(), it.text("message").orEmpty())
            }
        return ApiException.of(
            ApiException.Fields(
                status = answer.status,
                code = error?.text("code") ?: ApiException.codeOf(answer.status),
                message = error?.text("message") ?: "HTTP ${answer.status}",
                details = details,
                requestId = REQUEST_ID_HEADERS.firstNotNullOfOrNull { answer.header(it) },
                retryAfter = retryAfter,
            ),
        )
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private suspend fun Call.await(): Answer =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { cancel() }
            enqueue(
                object : Callback {
                    override fun onFailure(
                        call: Call,
                        e: IOException,
                    ) {
                        continuation.resumeWithException(e)
                    }

                    override fun onResponse(
                        call: Call,
                        response: Response,
                    ) {
                        try {
                            val text = response.use { it.body.string() }
                            continuation.resume(Answer(response.code, text) { response.header(it) })
                        } catch (e: IOException) {
                            continuation.resumeWithException(e)
                        }
                    }
                },
            )
        }

    private companion object {
        const val USER_AGENT = "clickambassador-kotlin/$VERSION"
        const val BACKOFF_BASE_MILLIS = 500L
        const val BACKOFF_MAX_MILLIS = 8_000L
        const val RETRY_AFTER_MAX_MILLIS = 60_000L
        val JSON = "application/json".toMediaType()
        val BODY_METHODS = setOf("POST", "PUT", "PATCH")
        val REQUEST_ID_HEADERS = listOf("X-Request-Id", "Request-Id", "CF-Ray")

        fun backoff(attempt: Int): Long {
            val ceiling = minOf(BACKOFF_MAX_MILLIS, BACKOFF_BASE_MILLIS shl minOf(attempt, 10))
            return ceiling / 2 + Random.nextLong(ceiling / 2 + 1)
        }

        fun toJson(value: Any?): JsonElement =
            when (value) {
                null -> JsonNull
                is JsonElement -> value
                is String -> JsonPrimitive(value)
                is Number -> JsonPrimitive(value)
                is Boolean -> JsonPrimitive(value)
                is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k.toString() to toJson(v) })
                is Iterable<*> -> JsonArray(value.map { toJson(it) })
                else -> throw IllegalArgumentException("Cannot write ${value::class.simpleName} as JSON")
            }
    }
}
