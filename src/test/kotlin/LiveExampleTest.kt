import com.clickambassador.sdk.ClickAmbassador
import com.clickambassador.sdk.UnauthorizedException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.net.HttpURLConnection
import java.net.URI
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Runs against the live API using only what needs no credentials. Skipped when it cannot be reached. */
class LiveExampleTest {
    @BeforeTest
    fun online() {
        val reachable =
            runCatching {
                val connection = URI("${ClickAmbassador.DEFAULT_BASE_URL}/api/v1/operations").toURL().openConnection() as HttpURLConnection
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                connection.responseCode == 200
            }.getOrDefault(false)
        assumeTrue(reachable, "the live API is not reachable")
    }

    @Test
    fun thePublicExampleRuns() = PublicMarketplace.main(emptyArray())

    @Test
    fun theOperationsIndexAndThePublicReadsDecode() =
        runBlocking {
            ClickAmbassador(baseUrl = ClickAmbassador.DEFAULT_BASE_URL).use { client ->
                assertTrue(client.operations.list().isNotEmpty())
                assertTrue(
                    client.publicApi.levels
                        .list()
                        .levels
                        .isNotEmpty(),
                )
                client.publicApi.categories.list()
                client.publicApi.industries.list()
                client.publicApi.companies.list()
                client.publicApi.creators.list()
                Unit
            }
        }

    @Test
    fun aWrongTokenIsUnauthorized() =
        runBlocking {
            ClickAmbassador("ca_org_not_a_token", ClickAmbassador.DEFAULT_BASE_URL).use { client ->
                val e = assertFailsWith<UnauthorizedException> { client.me.get() }
                assertEquals(401, e.status)
                assertEquals("unauthorized", e.code)
            }
        }
}
