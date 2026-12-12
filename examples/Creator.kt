import com.clickambassador.sdk.ClickAmbassador
import kotlinx.coroutines.runBlocking

/** Acting as a creator. Needs CLICKAMBASSADOR_API_KEY=ca_cre_... Run: ./gradlew example -Pname=Creator */
object Creator {
    @JvmStatic
    fun main(args: Array<String>) =
        runBlocking {
            ClickAmbassador().use { client ->
                val me = client.me.get()
                println("Acting as creator ${me.creator?.username}")

                println("Campaigns you could join:")
                client.marketplace.campaigns
                    .search {
                        availableOnly = true
                        limit = 5
                    }.data
                    .forEach { println("  ${it.name} by ${it.orgName}") }

                println("Campaigns you are in:")
                client.creator.campaigns
                    .listAll()
                    .collect { println("  $it") }

                val balance = client.creator.balance.get()
                println("Available: ${balance.availableCents} cents (pending ${balance.pendingCents})")
            }
        }
}
