import com.clickambassador.sdk.ApiException
import com.clickambassador.sdk.ClickAmbassador
import com.clickambassador.sdk.RequestOptions
import kotlinx.coroutines.runBlocking

/**
 * Acting inside an organization. Needs CLICKAMBASSADOR_API_KEY=ca_org_... Run: ./gradlew example -Pname=Business
 *
 * Changes nothing: publishing is only a dry run.
 */
object Business {
    @JvmStatic
    fun main(args: Array<String>) =
        runBlocking {
            ClickAmbassador().use { client ->
                val me = client.me.get()
                println("Acting as ${me.user.email} in ${me.organization?.name} (${me.organization?.role})")

                client.campaigns.listAll().collect { campaign ->
                    // Money is integer cents next to a currency.
                    println(
                        "  ${campaign.name} [${campaign.status}]: " +
                            "${campaign.spendCents} of ${campaign.budgetCents} ${campaign.currency} cents spent",
                    )
                }

                val draft =
                    client.campaigns
                        .list {
                            status = "draft"
                            limit = 1
                        }.data
                        .firstOrNull() ?: return@runBlocking
                try {
                    val published = client.campaigns.publish(draft.id, RequestOptions.DryRun)
                    println("Publishing \"${published.name}\" would make it ${published.status}")
                } catch (e: ApiException) {
                    println("\"${draft.name}\" is not ready: ${e.message} (${e.code}) ${e.details}")
                }
            }
        }
}
