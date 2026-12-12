package com.clickambassador.sdk

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.Collections

/** A local HTTP server that answers with what the test says and remembers what it was asked. */
internal class MockApi(
    private val handler: (Call) -> Answer,
) : AutoCloseable {
    class Call(
        val method: String,
        val path: String,
        val query: String?,
        private val headers: Map<String, List<String>>,
        val body: String,
    ) {
        fun header(name: String): String? =
            headers.entries
                .firstOrNull { it.key.equals(name, ignoreCase = true) }
                ?.value
                ?.first()
    }

    class Answer(
        val status: Int,
        val body: String,
        val headers: Map<String, String> = mapOf("Content-Type" to "application/json"),
    )

    val calls: MutableList<Call> = Collections.synchronizedList(mutableListOf())
    val sleeps: MutableList<Long> = Collections.synchronizedList(mutableListOf())
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    init {
        server.createContext("/") { exchange ->
            val uri = exchange.requestURI
            val call =
                Call(
                    exchange.requestMethod,
                    uri.rawPath,
                    uri.rawQuery,
                    exchange.requestHeaders.toMap(),
                    exchange.requestBody.readAllBytes().decodeToString(),
                )
            calls += call
            val answer = handler(call)
            answer.headers.forEach { (name, value) -> exchange.responseHeaders.add(name, value) }
            val bytes = answer.body.encodeToByteArray()
            exchange.sendResponseHeaders(answer.status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    val url: String get() = "http://127.0.0.1:${server.address.port}"

    /** A client for this server: strict decoding, no real sleeping. */
    fun client(
        apiKey: String?,
        maxRetries: Int = 2,
    ): ClickAmbassador =
        ClickAmbassador(
            apiKey = apiKey,
            baseUrl = url,
            timeout = kotlin.time.Duration.parse("10s"),
            maxRetries = maxRetries,
            httpClient = null,
            env = { null },
            strict = true,
            sleep = { sleeps += it },
        )

    override fun close() = server.stop(0)
}
