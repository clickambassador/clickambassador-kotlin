package com.clickambassador.sdk

import com.clickambassador.sdk.resources.Resources
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement
import okhttp3.OkHttpClient
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The Click Ambassador API client. One object, safe to share between coroutines and threads.
 *
 * ```
 * val client = ClickAmbassador()                          // CLICKAMBASSADOR_API_KEY
 * val me = client.me.get()
 * client.campaigns.listAll().collect { println(it.name) } // an organization token (ca_org_...)
 * client.creator.campaigns.list()                         // a creator token (ca_cre_...)
 * client.publicApi.campaigns.list()                       // no token at all
 * ```
 *
 * The resources are generated from the API's OpenAPI document; see [Resources] for the list.
 */
class ClickAmbassador private constructor(
    private val transport: Transport,
    private val ownedHttpClient: OkHttpClient?,
) : Resources(transport),
    AutoCloseable {
    /**
     * @param apiKey the token: `ca_org_...` to act in an organization, `ca_cre_...` to act as a creator.
     *   Default: `CLICKAMBASSADOR_API_KEY`. Not needed for the public marketplace reads.
     * @param baseUrl the API's origin. Default: `CLICKAMBASSADOR_BASE_URL`, else [DEFAULT_BASE_URL].
     * @param timeout the time one attempt may take
     * @param maxRetries how often a failed attempt is repeated (429, 5xx and network errors; with backoff,
     *   honouring Retry-After); 0 turns retries off
     * @param httpClient your own OkHttp client (proxy, TLS, interceptors). The SDK does not close it.
     */
    constructor(
        apiKey: String? = null,
        baseUrl: String? = null,
        timeout: Duration = 30.seconds,
        maxRetries: Int = 2,
        httpClient: OkHttpClient? = null,
    ) : this(apiKey, baseUrl, timeout, maxRetries, httpClient, System::getenv, false, { delay(it) })

    internal constructor(
        apiKey: String?,
        baseUrl: String?,
        timeout: Duration,
        maxRetries: Int,
        httpClient: OkHttpClient?,
        env: (String) -> String?,
        strict: Boolean,
        sleep: suspend (Long) -> Unit,
    ) : this(
        httpClient ?: OkHttpClient(),
        httpClient == null,
        apiKey.orEnv(env, "CLICKAMBASSADOR_API_KEY"),
        baseUrl.orEnv(env, "CLICKAMBASSADOR_BASE_URL") ?: DEFAULT_BASE_URL,
        timeout,
        maxRetries,
        strict,
        sleep,
    )

    @Suppress("LongParameterList")
    private constructor(
        http: OkHttpClient,
        owned: Boolean,
        apiKey: String?,
        baseUrl: String,
        timeout: Duration,
        maxRetries: Int,
        strict: Boolean,
        sleep: suspend (Long) -> Unit,
    ) : this(Transport(apiKey, baseUrl, timeout, maxRetries, http, strict, sleep), http.takeIf { owned })

    /**
     * Runs any operation by id with one flat map of its path, query and body fields, and returns the whole JSON
     * answer. For an operation this version of the SDK has no method for, or to work untyped. Values may be
     * strings, numbers, booleans, null, lists, maps or JsonElements.
     */
    suspend fun request(
        operationId: String,
        params: Map<String, Any?> = emptyMap(),
        options: RequestOptions = RequestOptions.Default,
    ): JsonElement = transport.request(Operations[operationId], params, options)

    /** Runs one of the [Operations] constants with a flat map of its fields and returns the typed result. */
    suspend fun <T> request(
        operation: Operation<T>,
        params: Map<String, Any?> = emptyMap(),
        options: RequestOptions = RequestOptions.Default,
    ): T = transport.requestTyped(operation, params, options)

    /** Releases the HTTP threads and connections the client created. A client you gave an OkHttpClient leaves it alone. */
    override fun close() {
        ownedHttpClient?.run {
            dispatcher.executorService.shutdown()
            connectionPool.evictAll()
        }
    }

    companion object {
        /** Where the API lives unless `CLICKAMBASSADOR_BASE_URL` or the constructor says otherwise. */
        const val DEFAULT_BASE_URL: String = "https://clickambassador.com"

        private fun String?.orEnv(
            env: (String) -> String?,
            name: String,
        ): String? = this?.takeIf { it.isNotBlank() } ?: env(name)?.takeIf { it.isNotBlank() }
    }
}
