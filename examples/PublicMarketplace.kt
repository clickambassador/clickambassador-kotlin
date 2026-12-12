import com.clickambassador.sdk.ClickAmbassador
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.runBlocking

/** The public marketplace, with no token at all. Run: ./gradlew example -Pname=PublicMarketplace */
object PublicMarketplace {
    @JvmStatic
    fun main(args: Array<String>) =
        runBlocking {
            ClickAmbassador().use { client ->
                println("Open campaigns:")
                var shown = 0
                client.publicApi.campaigns.listAll { sort = "newest" }.take(10).collect { campaign ->
                    println("  ${campaign.name} by ${campaign.orgName} (${campaign.type})")
                    shown++
                }
                if (shown == 0) println("  none right now")

                println("Creator levels:")
                client.publicApi.levels.list().levels.forEach { level ->
                    println("  ${level.label}: ${level.summary}")
                }
            }
        }
}
