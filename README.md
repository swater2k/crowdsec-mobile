# CS Mobile

Native Android companion app for [CrowdSec Web UI](https://github.com/TheDuffman85/crowdsec-web-ui).

The app talks to the Web UI's HTTP API, not to the CrowdSec LAPI directly. Your LAPI stays private, and multi-instance setups, read-only roles and allowlist checks work exactly as in the browser.

## Features

- Sign in with username and password, with optional TOTP
- Dashboard with totals and top scenarios, countries, IPs and targets
- Alerts with structured search, paging and a detail view
- Active decisions: search, remove, and add a ban or captcha for an IP or range
- Allowlist protection: shows the matching allowlists and asks before overriding them
- Respects read-only users: write actions are hidden
- Material You with dynamic colors and a dark theme

## Requirements

- Android 8.0 (API 26) or newer
- CrowdSec Web UI with password login enabled (SSO-only setups are not supported yet)

## Connecting

Enter the address you use in the browser, including a base path if you have one, for example `https://crowdsec.example.com`.

### Behind an auth proxy (Authelia, Authentik, …)

The app cannot complete a forward-auth login flow. Because the Web UI has its own login, let `/api/*` bypass the proxy for the Web UI's host, or reach the Web UI through your VPN without the proxy. The app shows a hint when it gets a redirect instead of JSON.

### Self-signed certificates

User-installed CA certificates are trusted, so an internal CA (for example Caddy's `tls internal` or step-ca) works once its root certificate is installed on the phone. Plain `http://` is allowed for LAN/VPN use, and the app warns about it.

## Security

- The session cookie is stored encrypted with a key held in the Android Keystore.
- Your password is not stored.
- Signing out ends the session on the server.
