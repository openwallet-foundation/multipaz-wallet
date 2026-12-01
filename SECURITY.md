[//]: # (SPDX-License-Identifier: CC-BY-4.0)
# Security Policy

## Demo and Reference Scope

`multipaz-wallet` (`androidApp`, `iosApp`, `webApp`, `shared`, `backend`, and
`facematcher`) is a demonstration and reference wallet implementation built on
the [Multipaz SDK](https://github.com/openwallet-foundation/multipaz).

- **Not a supported production product:** This codebase is intended as demo and
  reference code. Do not deploy it in production environments or rely on it to
  protect real user data or credentials without your own security review and
  hardening.
- **No security advisories or CVEs:** This repository is out of scope for
  formal security advisories, CVE assignment, embargoed coordinated disclosure,
  and bug bounties.

## Reporting Security Bugs (Including Hosted Servers)

Although this repository is demo and reference code, the Multipaz project
operates hosted instances of the wallet backend and prebuilt apps
(https://wallet.multipaz.org, https://dev.wallet.multipaz.org, and
https://apps.multipaz.org). We appreciate reports of security bugs affecting
either the codebase or these hosted services and will triage and address them
on a best-effort basis.

- **Security bugs affecting hosted servers or sensitive issues:** Please report
  privately using GitHub's
  [private vulnerability reporting form](https://github.com/openwallet-foundation/multipaz-wallet/security/advisories/new)
  so we can investigate and fix the issue before details become public. Note
  that we use this form solely as a private intake channel and do not publish
  security advisories or request CVEs for `multipaz-wallet`. Alternatively, you
  may email the Multipaz Security Team listed in the
  [Multipaz Security Policy](https://github.com/openwallet-foundation/multipaz/blob/main/SECURITY.md#security-team).
- **Non-sensitive bugs and hardening suggestions:** Please open a standard
  [GitHub issue](https://github.com/openwallet-foundation/multipaz-wallet/issues).

### Guidelines for Testing Hosted Services

- Prefer testing against a local instance (`./gradlew :backend:run`) whenever
  possible.
- Do not perform destructive testing, denial-of-service or automated flooding,
  or access data belonging to other users on hosted `*.multipaz.org` services.
- Note that https://dev.wallet.multipaz.org intentionally accepts untrusted or
  debug client builds, `default_configuration.json` contains intentionally
  public development keys, and Developer Mode includes features such as
  self-signed demo documents (`multipaz-wallet-in-app-iaca.pem`); these are by
  design and not security vulnerabilities.

## Reporting Core Multipaz SDK Vulnerabilities

If you believe you have found a security vulnerability in the underlying
Multipaz SDK libraries (`org.multipaz:multipaz` and related published SDK
artifacts), please report it under the core repository's full vulnerability
disclosure policy:

- https://github.com/openwallet-foundation/multipaz/security/advisories
- https://github.com/openwallet-foundation/multipaz/blob/main/SECURITY.md
