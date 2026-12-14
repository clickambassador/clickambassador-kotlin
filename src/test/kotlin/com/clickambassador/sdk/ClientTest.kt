package com.clickambassador.sdk

import com.clickambassador.sdk.params.TokensCreateParams
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class ClientTest {
    private val brand =
        """{"id":"b1","orgId":"o1","name":"Acme","website":null,"description":null,"logoUrl":null,"createdAt":"2026-01-02T03:04:05.000Z"}"""

    private fun error(
        code: String,
        message: String,
    ) = """{"error":{"code":"$code","message":"$message"}}"""

    private fun mock(
        handler: (MockApi.Call) -> MockApi.Answer,
        test: suspend (MockApi) -> Unit,
    ) = MockApi(handler).use { api -> runBlocking { test(api) } }

    @Test
    fun versionMatchesTheBuild() = assertEquals(System.getProperty("sdk.version"), VERSION)

    @Test
    fun sendsTokenUserAgentAndAFreshIdempotencyKeyPerMutatingCall() =
        mock({ MockApi.Answer(201, """{"data":$brand}""") }) { api ->
            val client = api.client("ca_org_secret")
            val created = client.brands.create { name = "Acme" }
            client.brands.create { name = "Acme" }
            client.brands.create(RequestOptions(idempotencyKey = "mine")) { name = "Acme" }

            assertEquals("Acme", created.name)
            val first = api.calls[0]
            assertEquals("POST", first.method)
            assertEquals("/api/v1/brands", first.path)
            assertEquals("Bearer ca_org_secret", first.header("Authorization"))
            assertEquals("clickambassador-kotlin/$VERSION", first.header("User-Agent"))
            assertEquals("""{"name":"Acme"}""", first.body)
            assertNotNull(first.header("Idempotency-Key"))
            assertNotEquals(first.header("Idempotency-Key"), api.calls[1].header("Idempotency-Key"))
            assertEquals("mine", api.calls[2].header("Idempotency-Key"))
        }

    @Test
    fun readsCarryNoIdempotencyKey() =
        mock({ MockApi.Answer(200, """{"data":[]}""") }) { api ->
            api.client("ca_org_x").brands.list()
            assertNull(api.calls[0].header("Idempotency-Key"))
        }

    @Test
    fun unsetFieldsAreNotSentAndNullIsSentAsNull() =
        mock({ MockApi.Answer(422, error("invalid", "no")) }) { api ->
            val client = api.client("ca_org_x")
            assertFailsWith<InvalidRequestException> {
                client.tokens.create {
                    name = "ci"
                    scopes = listOf("campaigns:read")
                    dailySpendCapCents = null
                }
            }
            assertEquals("""{"name":"ci","scopes":["campaigns:read"],"dailySpendCapCents":null}""", api.calls[0].body)
            assertFailsWith<IllegalArgumentException> { client.tokens.create { name = "ci" } }
            assertEquals(1, api.calls.size)
            assertFailsWith<NoSuchElementException> { TokensCreateParams().name }
        }

    @Test
    fun retriesRateLimitsHonouringRetryAfterWithTheSameKey() {
        val n = AtomicInteger()
        mock({
            if (n.getAndIncrement() == 0) {
                MockApi.Answer(429, error("rate_limited", "slow down"), mapOf("Retry-After" to "2"))
            } else {
                MockApi.Answer(201, """{"data":$brand}""")
            }
        }) { api ->
            api.client("ca_org_x").brands.create { name = "Acme" }
            assertEquals(2, api.calls.size)
            assertEquals(listOf(2000L), api.sleeps.toList())
            assertEquals(api.calls[0].header("Idempotency-Key"), api.calls[1].header("Idempotency-Key"))
        }
    }

    @Test
    fun givesUpAfterMaxRetriesWithBackoffBetween() =
        mock({ MockApi.Answer(503, "<html>bad gateway</html>") }) { api ->
            val e = assertFailsWith<InternalServerException> { api.client("ca_org_x").brands.list() }
            assertEquals(503, e.status)
            assertEquals("internal", e.code)
            assertEquals(3, api.calls.size)
            assertEquals(2, api.sleeps.size)
            assertTrue(api.sleeps[0] in 250..500, api.sleeps.toString())
            assertTrue(api.sleeps[1] in 500..1000, api.sleeps.toString())

            api.calls.clear()
            assertFailsWith<InternalServerException> { api.client("ca_org_x").brands.list(RequestOptions(maxRetries = 0)) }
            assertEquals(1, api.calls.size)
        }

    @Test
    fun doesNotRetryWhatCannotSucceed() =
        mock({
            if (it.path.endsWith("/brands")) {
                MockApi.Answer(501, error("unsupported", "not on this platform"))
            } else {
                MockApi.Answer(409, error("conflict", "already published"))
            }
        }) { api ->
            val client = api.client("ca_org_x")
            assertFailsWith<UnsupportedException> { client.brands.list() }
            val e = assertFailsWith<ConflictException> { client.campaigns.publish("c1") }
            assertEquals("already published", e.message)
            assertEquals(2, api.calls.size)
        }

    @Test
    fun mapsInvalidWithFieldDetailsAndRequestId() =
        mock({
            MockApi.Answer(
                422,
                """{"error":{"code":"invalid","message":"The request is not valid","details":[{"path":"name","message":"Too short"}]}}""",
                mapOf("Content-Type" to "application/json", "CF-Ray" to "abc-EWR"),
            )
        }) { api ->
            val e = assertFailsWith<InvalidRequestException> { api.client("ca_org_x").brands.create { name = "" } }
            assertEquals(422, e.status)
            assertEquals("invalid", e.code)
            assertEquals("The request is not valid", e.message)
            assertEquals(listOf(ApiException.Detail("name", "Too short")), e.details)
            assertEquals("abc-EWR", e.requestId)
        }

    @Test
    fun rateLimitedCarriesRetryAfterWhenRetriesAreOff() =
        mock({ MockApi.Answer(429, error("rate_limited", "slow down"), mapOf("Retry-After" to "17")) }) { api ->
            val e = assertFailsWith<RateLimitedException> { api.client("ca_org_x", maxRetries = 0).brands.list() }
            assertEquals(17.seconds, e.retryAfter)
        }

    @Test
    fun networkErrorsAreRetriedThenReported() {
        val sleeps = mutableListOf<Long>()
        val client = ClickAmbassador("ca_org_x", "http://127.0.0.1:1", 5.seconds, 2, null, { null }, true, { sleeps += it })
        assertFailsWith<ApiConnectionException> { runBlocking { client.brands.list() } }
        assertEquals(2, sleeps.size)
        client.close()
    }

    @Test
    fun collectsEveryPageByOffsetAndOnlyAsFarAsNeeded() =
        mock({ call ->
            val offset =
                Regex("offset=(\\d+)")
                    .find(call.query.orEmpty())
                    ?.groupValues
                    ?.get(1)
                    ?.toInt() ?: 0
            val data =
                (offset until minOf(offset + 2, 5)).joinToString(",") {
                    """{"id":"b$it","name":"n","type":"clipping","status":"active","accessMode":"open","currency":"USD",""" +
                        """"budgetCents":250000,"paidCents":0,"startsAt":null,"endsAt":null,"createdAt":"2026-01-02T03:04:05.000Z",""" +
                        """"spendCents":0,"participants":0,"views":0,"conversions":0}"""
                }
            MockApi.Answer(200, """{"data":[$data],"pagination":{"limit":2,"offset":$offset,"total":5}}""")
        }) { api ->
            val all =
                api.client("ca_org_x").campaigns.listAll {
                    limit = 2
                    status = "active"
                }
            assertEquals(listOf("b0", "b1", "b2", "b3", "b4"), all.toList().map { it.id })
            assertEquals(3, api.calls.size)
            assertEquals("limit=2&status=active&offset=4", api.calls[2].query)
            assertEquals(250_000L, all.first().budgetCents)
            assertEquals(4, api.calls.size)
        }

    @Test
    fun collectsEveryPageByNumberWithoutCredentials() =
        mock({ call ->
            val page =
                Regex("page=(\\d+)")
                    .find(call.query.orEmpty())
                    ?.groupValues
                    ?.get(1)
                    ?.toInt() ?: 1
            val card =
                """{"id":"c$page","name":"n","description":null,"type":"clipping","status":"active","accessMode":"open",""" +
                    """"platforms":[],"industry":null,"startsAt":null,"endsAt":null,"orgName":"o","orgVerified":false,"brand":null,""" +
                    """"headline":{"type":"clipping"},"summary":null,"coverUrl":null}"""
            MockApi.Answer(200, """{"data":[$card],"pagination":{"page":$page,"pageSize":1,"hasMore":${page < 3}}}""")
        }) { api ->
            val ids =
                api
                    .client(null)
                    .publicApi.campaigns
                    .listAll()
                    .toList()
                    .map { it.id }
            assertEquals(listOf("c1", "c2", "c3"), ids)
            assertEquals(listOf(null, "page=2", "page=3"), api.calls.map { it.query })
            assertNull(api.calls[0].header("Authorization"))
            assertFailsWith<IllegalStateException> { api.client(null).me.get() }
        }

    @Test
    fun dryRunIsSentOnlyWhereSupported() =
        mock({ MockApi.Answer(200, """{"data":$brand}""") }) { api ->
            val client = api.client("ca_org_x")
            assertFailsWith<IllegalArgumentException> { client.campaigns.refund("c1", RequestOptions.DryRun) }
            assertEquals(0, api.calls.size)
            assertTrue(Operations.CAMPAIGNS_PUBLISH.dryRun)
            client.request("campaigns.publish", mapOf("id" to "c 1"), RequestOptions.DryRun)
            assertEquals("/api/v1/campaigns/c%201/publish", api.calls[0].path)
            assertEquals("dry_run=true", api.calls[0].query)
        }

    @Test
    fun requestByIdSplitsPathQueryAndBodyAndReturnsTheWholeAnswer() =
        mock({ MockApi.Answer(200, """{"data":$brand}""") }) { api ->
            val client = api.client("ca_org_x")
            val answer = client.request("brands.update", mapOf("id" to "b1", "name" to "New"))
            assertEquals(
                "Acme",
                answer.jsonObject["data"]!!
                    .jsonObject["name"]!!
                    .jsonPrimitive.content,
            )
            assertEquals("/api/v1/brands/b1", api.calls[0].path)
            assertEquals("""{"name":"New"}""", api.calls[0].body)
            assertFailsWith<IllegalArgumentException> { client.request("brands.update", mapOf("name" to "New")) }
            assertFailsWith<IllegalArgumentException> { client.request("nope.nothing") }
        }

    @Test
    fun csvReportsAreAskedForAsCsv() =
        mock({ MockApi.Answer(200, "creator,views\nann,3\n", mapOf("Content-Type" to "text/csv")) }) { api ->
            val csv =
                api
                    .client("ca_org_x")
                    .analytics.organization
                    .getCsv { report = "financial" }
            assertEquals("creator,views\nann,3\n", csv)
            assertEquals("text/csv", api.calls[0].header("Accept"))
            assertEquals("report=financial", api.calls[0].query)
        }

    @Test
    fun environmentConfiguresTheClientAndArgumentsWin() =
        mock({ MockApi.Answer(200, """{"data":[]}""") }) { api ->
            val env = mapOf("CLICKAMBASSADOR_API_KEY" to "ca_org_env", "CLICKAMBASSADOR_BASE_URL" to api.url)
            ClickAmbassador(null, null, 5.seconds, 2, null, env::get, true, {}).brands.list()
            assertEquals("Bearer ca_org_env", api.calls[0].header("Authorization"))
            ClickAmbassador("ca_org_arg", null, 5.seconds, 2, null, env::get, true, {}).brands.list()
            assertEquals("Bearer ca_org_arg", api.calls[1].header("Authorization"))
        }
}
