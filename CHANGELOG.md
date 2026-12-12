# Changelog

All notable changes to this project are written here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/)
and the project follows [Semantic Versioning](https://semver.org/).

## [0.1.0] - 2026-12-12

First release, generated from version 1.0.0 of the Click Ambassador API document.

### Added

- `ClickAmbassador` client for Kotlin/JVM (JDK 17+) on coroutines, kotlinx.serialization and OkHttp: token from
  `CLICKAMBASSADOR_API_KEY`, base URL from `CLICKAMBASSADOR_BASE_URL`, timeouts, and retries with backoff and jitter
  on 429, 5xx and network errors that honour `Retry-After`.
- A typed `suspend` function for each of the 206 operations, grouped by resource, for organization tokens
  (`ca_org_...`), creator tokens (`ca_cre_...`) and the public marketplace reads that need no token. Data classes for
  responses, a lambda with typed properties for input.
- An `Idempotency-Key` on every mutating call, generated unless given.
- `RequestOptions(dryRun = true)` for the operations that support a dry run.
- `...All()` functions that return a `Flow` over every page of a paged list.
- A sealed `ApiException` hierarchy per error code, with status, code, message, field details and request id.
- `client.request(operationId, params)` to call any operation by id.
- `scripts/generate.py`, which writes the typed surface from `openapi/openapi.json`.
