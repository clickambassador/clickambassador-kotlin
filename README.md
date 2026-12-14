# Click Ambassador Kotlin SDK

The official Kotlin client for the [Click Ambassador](https://clickambassador.com) API. Click Ambassador is a
creator-distribution marketplace: businesses run clipping campaigns (paid per verified view) and ambassador campaigns
(paid per referral outcome); creators join, publish, earn and get paid. Everything a business or a creator can do in
the dashboard is an API operation, and this SDK has a typed `suspend` function for each of them.

- Kotlin 2.x on the JVM (JDK 17 or later). Coroutines, kotlinx.serialization, OkHttp.
- Generated from version **1.0.0** of the API document (`openapi/openapi.json`, also `Operations.API_VERSION`).
- API reference: https://clickambassador.com/developers/api
- On Java without Kotlin? Use [clickambassador-java](https://github.com/clickambassador/clickambassador-java).

## Install

Today, from this repository's tags through [JitPack](https://jitpack.io) (no account needed):

```kotlin
// build.gradle.kts
repositories {
    mavenCentral()
    maven("https://jitpack.io")
}
dependencies {
    implementation("com.github.clickambassador:clickambassador-kotlin:v0.1.1")
}
```

From GitHub Packages, with the real coordinates (GitHub asks for a token with `read:packages` even for public packages):

```kotlin
repositories {
    mavenCentral()
    maven("https://maven.pkg.github.com/clickambassador/clickambassador-kotlin") {
        credentials {
            username = providers.gradleProperty("gpr.user").get()
            password = providers.gradleProperty("gpr.token").get()
        }
    }
}
dependencies {
    implementation("com.clickambassador:clickambassador-kotlin:0.1.1")
}
```

Or take the jar from the [release page](https://github.com/clickambassador/clickambassador-kotlin/releases) and check
where it was built:

```sh
gh attestation verify clickambassador-kotlin-0.1.1.jar --repo clickambassador/clickambassador-kotlin
```

From Maven Central (once published): `implementation("com.clickambassador:clickambassador-kotlin:0.1.1")`.

## Quickstart

Create a token in the dashboard under Developers, then:

```sh
export CLICKAMBASSADOR_API_KEY=ca_org_...   # or ca_cre_...
```

### As a business (organization token, `ca_org_...`)

```kotlin
import com.clickambassador.sdk.ClickAmbassador
import com.clickambassador.sdk.RequestOptions

val client = ClickAmbassador()

val me = client.me.get()                            // who the token is, its scopes and limits
println(me.organization?.name)

client.campaigns.listAll().collect { campaign ->
    println("${campaign.name} ${campaign.spendCents} ${campaign.currency}")
}

val draft = client.campaigns.create {
    name = "Spring launch clips"
    type = "clipping"
    platforms = listOf("tiktok", "instagram")
    currency = "USD"
    budgetCents = 250_000                           // $2,500.00
}

client.campaigns.publish(draft.id, RequestOptions.DryRun)   // would it publish? changes nothing
```

### As a creator (personal token, `ca_cre_...`)

```kotlin
val client = ClickAmbassador()

val open = client.marketplace.campaigns.search { availableOnly = true }

client.creator.campaigns.join(open.data.first().id)

client.creator.publications.submit {
    campaignId = open.data.first().id
    socialAccountId = client.socialAccounts.list().first().id
    url = "https://www.tiktok.com/@me/video/1"
}

println(client.creator.balance.get().availableCents)
```

### The public marketplace (no token)

```kotlin
val client = ClickAmbassador()
client.publicApi.campaigns.listAll().collect { println("${it.name} by ${it.orgName}") }
```

Runnable versions are in [`examples/`](examples): `./gradlew example -Pname=PublicMarketplace` (also `Business`,
`Creator`).

## How the client is shaped

Names follow the operation ids of the API: `campaigns.program.check` is `client.campaigns.program.check(id)`,
`creator.publications.submit` is `client.creator.publications.submit { ... }` and the `public.*` reads are under
`client.publicApi`. Operations for organization tokens and for creator tokens sit on the same client; the `creator`
prefix exists only where a name would otherwise collide, as in the API. Each function's KDoc states its audience,
scopes and flags.

- Every call is a `suspend` function; nothing blocks a thread. Paged lists also have an `...All` function that
  returns a cold `Flow`.
- Path parameters are arguments. Query parameters and the JSON body are set in the trailing lambda, on a typed
  `...Params` receiver. A property you never set is not sent; a nullable one set to `null` is sent as `null`.
  A missing required field throws `IllegalArgumentException` before anything is sent.
- Responses are `@Serializable` data classes in `com.clickambassador.sdk.models`. A call returns the `data` of the
  answer: a data class, a `List`, or a `Page` for paged lists. Where a list carries more (totals, unread counts) it
  returns a `...Response` class with those fields.
- Timestamps are ISO-8601 strings. Enumerations are strings, listed in the KDoc, so a value added by the API does
  not break a released client. Unknown response fields are ignored.
- Shapes the API declares as a union (a campaign's `terms`, for one) are `JsonElement`.

### Authentication and configuration

```kotlin
val client = ClickAmbassador(
    apiKey = "ca_org_...",                    // default: CLICKAMBASSADOR_API_KEY
    baseUrl = "https://clickambassador.com",  // default: CLICKAMBASSADOR_BASE_URL, then this
    timeout = 30.seconds,                     // per attempt
    maxRetries = 2,
    httpClient = myOkHttpClient,              // optional: proxy, TLS, interceptors
)
```

An organization token acts as one member inside one organization; a creator token acts as one creator. Each
operation needs a scope (`campaigns:read`, `campaigns:write`, ...; write includes read). `client.me.get()` tells
what a token may do. Requests are sent as `User-Agent: clickambassador-kotlin/<version>`. The client is safe to
share; create one. `client.close()` (or `use { }`) releases the HTTP threads it created, which lets a short program
exit at once.

### Errors

Every failure of the API is `{ "error": { "code", "message", "details"? } }` and becomes an exception:

| Exception | Code | Status |
| --- | --- | --- |
| `UnauthorizedException` | `unauthorized` | 401 |
| `ForbiddenException` | `forbidden` | 403 |
| `NotFoundException` | `not_found` | 404 |
| `ConflictException` | `conflict` | 409 |
| `InvalidRequestException` | `invalid` | 422 |
| `RateLimitedException` | `rate_limited` | 429 |
| `InternalServerException` | `internal` | 500 |
| `UnsupportedException` | `unsupported` | 501 |

All are subclasses of the sealed `ApiException` (`status`, `code`, `message`, `details` with the field paths of an
`invalid` answer, `requestId`, `retryAfter`). `ApiConnectionException` means the API could not be reached. Both
extend `ClickAmbassadorException`.

```kotlin
try {
    client.campaigns.publish(id)
} catch (e: InvalidRequestException) {
    e.details.forEach { println("${it.path}: ${it.message}") }
} catch (e: ApiException) {
    println("${e.code} ${e.message} ${e.requestId}")
}
```

### Pagination

`list { }` returns one page (`data`, `pagination`); `listAll { }` (and `searchAll { }`) returns a `Flow` of every
item that fetches the following pages as it is collected, whether the list is paged by offset or by page number.
`take(10)` stops fetching after the page that holds the tenth item.

```kotlin
val page = client.campaigns.list { limit = 50; offset = 100 }
client.campaigns.listAll { status = "active" }.collect { ... }
```

### Retries and idempotency

A failed attempt is repeated up to `maxRetries` times (default 2) on 429, 500, 502, 503, 504 and network errors,
with exponential backoff and jitter, waiting as long as `Retry-After` says when the API sends it. The rate limit is
600 requests a minute per token.

A retry is only made when it is safe: reads, and mutating calls that carry an `Idempotency-Key`. The client
generates a key for every mutating call, so its own retries never act twice; the API replays the first result for
24 hours. Pass your own key when a retry may come from your side, after a crash for example:

```kotlin
client.campaigns.fund(id, RequestOptions(idempotencyKey = "fund-$invoiceId")) { amountCents = 50_000 }
```

The same key with a different request is a `ConflictException`.

### Dry run

Operations whose `Operation.dryRun` is true (`campaigns.publish`, `campaigns.fund`, `orders.place`,
`creator.campaigns.join`, `creator.invitations.accept`, `creator.publications.submit`, `creator.payouts.request`)
take `RequestOptions.DryRun`: the API validates and answers as the real call would, and changes nothing. Asking any
other operation for a dry run throws `IllegalArgumentException` before anything is sent.

### Money

Amounts are integer cents (`Long`) next to a currency, never floating point: `budgetCents = 250_000` is 2,500.00.
Operations that move money (`campaigns.fund`, `campaigns.refund`, `orders.place`, `orders.pay`, `orders.approve`,
`participations.activity_bonus.pay`, `creator.payouts.request`) need the `money:write` scope in addition to their
own and count against the token's optional daily spending cap; over the cap they answer `ForbiddenException`.
Give an agent a token with a cap, try the call with a dry run first where it is supported, and pass an
idempotency key you can reproduce.

### Any operation by id

```kotlin
val answer: JsonElement = client.request("campaigns.get", mapOf("id" to campaignId))   // the whole JSON answer
val campaign: Campaign = client.request(Operations.CAMPAIGNS_PUBLISH, mapOf("id" to campaignId), RequestOptions.DryRun)
```

The map holds path, query and body fields together. `Operations.all` lists every operation with its method, path,
audience, scopes and flags.

## Versioning

The SDK follows semantic versioning; while it is 0.x a minor version may change the Kotlin API. Each release states
the API document version it was generated from. The API itself only adds: operation ids, paths and field names
are permanent. Changes are in [CHANGELOG.md](CHANGELOG.md).

## Development

```sh
python3 scripts/generate.py   # rewrites src/generated from openapi/openapi.json (Python 3, no packages)
./gradlew build               # ktlint, compile (warnings are errors), tests, jars
./gradlew ktlintFormat        # fix style
```

Hand-written code (transport, retries, errors, pagination) is in `src/main/kotlin`; everything in `src/generated`
is written by the generator and replaced on each run. The tests call every operation of the vendored document
against a local mock built from its schemas; `LiveExampleTest` runs the public example against the live API and is
skipped when offline.

Workflows: `ci.yml` (generated code up to date, ktlint, build and tests on JDK 17, 21 and 25), `sync-spec.yml`
(daily: fetches the live API document, regenerates and opens a pull request when something changed) and
`release.yml` (on a `v*` tag: build, provenance attestation, GitHub Release, GitHub Packages).

### Publishing (for maintainers)

Tag `vX.Y.Z` after setting `version` in `gradle.properties`, `VERSION` in `Version.kt` and the CHANGELOG. GitHub
Packages needs nothing. For Maven Central, once:

1. Sign in at https://central.sonatype.com and add the namespace `com.clickambassador`; verify it with the DNS TXT
   record the portal shows on clickambassador.com.
2. Generate a user token there and store it as the repository secrets `MAVEN_CENTRAL_USERNAME` and
   `MAVEN_CENTRAL_PASSWORD`.
3. Create a GPG key for support@clickambassador.com, publish its public half to `keys.openpgp.org`, and store the
   armored private key and its passphrase as `MAVEN_GPG_PRIVATE_KEY` and `MAVEN_GPG_PASSPHRASE`.

With those secrets present `release.yml` signs the artifacts and uploads them to the Central Portal; without them
it skips that step with a notice. The javadoc jar is empty (Maven Central only asks that it exists); the KDoc is in
the sources jar.

## Links

- Developers: https://clickambassador.com/developers
- API reference: https://clickambassador.com/developers/api
- OpenAPI document: https://clickambassador.com/api/v1/openapi.json
- For agents: https://clickambassador.com/llms.txt and the MCP server at `https://clickambassador.com/api/mcp`
- Security: [SECURITY.md](SECURITY.md) (security@clickambassador.com)
- Support: support@clickambassador.com

MIT License. Copyright Click Ambassador.
