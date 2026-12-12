# Security

Report a vulnerability in this SDK or in the Click Ambassador API to **security@clickambassador.com**. Please do not
open a public issue for it. Say what you found, how to reproduce it and which version you used; we answer within
three working days and tell you when a fix is released.

Never put an API token in an issue, a pull request or a log. If a token leaked, revoke it at
https://clickambassador.com (Developers, in the business or creator dashboard) or with `tokens.revoke`.

## Checking a release

Every release artifact carries a build-provenance attestation made by GitHub Actions in this repository:

```sh
gh attestation verify clickambassador-kotlin-0.1.0.jar --repo clickambassador/clickambassador-kotlin
```

Only the latest release receives fixes.
