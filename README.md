# LAPI Mobile for CrowdSec

Unofficial native Android app for self-hosted [CrowdSec](https://github.com/crowdsecurity/crowdsec). It talks directly to your CrowdSec Local API (LAPI). No extra dashboard, server component or cloud service is needed.

<p>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="200" alt="Dashboard">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="200" alt="Alerts">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="200" alt="Decisions">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="200" alt="IP profile">
</p>

Screenshots show the built-in demo mode: all addresses are from documentation ranges, all names are made up.

## Features

- Dashboard for the last 24 hours, 7 days or 30 days: alert count, active decisions, a chart of alerts per hour or day, and top scenarios, countries, sources and networks – tap an entry to see its alerts or the IP profile
- Alerts, newest first, with paging and a detail view including the alert's metadata
- Search: IPs and CIDR ranges are filtered by the LAPI; scenario, country or AS are filtered in the app
- Active decisions from your own agents and manual bans, with a "manual only" filter
- Add a ban or captcha for an IP or range, the same way `cscli decisions add` does
- Remove decisions
- Allowlist check before banning, with an explicit override (needs a CrowdSec version with central allowlists)
- Unban by filter: all decisions for an IP/range or an exact scenario at once
- Extend a decision to 4 hours, 24 hours, 7 or 30 days from now
- Manage tab: view allowlists (read-only), activity of machines and bouncers (from the LAPI metrics)
- Delete alerts (single or all for an IP) – only from IPs listed in the LAPI's `trusted_ips`
- IP profile: everything your LAPI knows about an IP on one page, optionally enriched by the CrowdSec CTI
- Protected IPs: alarm with Unban button as soon as your own IP (or office, family …) gets a decision
- App lock with fingerprint, face or device PIN – when opening and/or before changes
- Several LAPIs as profiles; switch on the dashboard, notifications cover all profiles
- Notifications (see below)
- Two home screen widgets: overview (active decisions, alerts of the last 24 h) and latest alerts
- English, German, French and Spanish; on Android 13+ the language can be set per app
- Material You with dynamic colors and a dark theme
- Demo mode with made-up data: try the app without a LAPI (**Try with demo data** on the first screen)

Community blocklist (CAPI) and third-party list entries are left out. There are far too many of them to browse on a phone.

## Installation

- **[Obtainium](https://github.com/ImranR98/Obtainium)** (recommended): add `https://github.com/swater2k/crowdsec-mobile` as an app. Obtainium installs the APK from the GitHub releases and keeps it up to date.
- **Manually:** download the APK from the [latest release](https://github.com/swater2k/crowdsec-mobile/releases/latest) and install it.

Google Play will follow. Its builds are signed by Google, so they cannot update an APK installed from GitHub (and vice versa).

## Requirements

- Android 8.0 (API 26) or newer
- A CrowdSec LAPI that the phone can reach, ideally through your VPN

## Setup

### 1. Create a machine for the app

The app logs in as its own machine. Bouncer API keys can only read decisions.

```sh
cscli machines add mobile --password '<a long random password>' -f /dev/null
```

With Docker:

```sh
docker exec crowdsec cscli machines add mobile --password '<a long random password>' -f /dev/null
```

`-f /dev/null` keeps cscli from overwriting the agent's own credentials file.

To lock the app out again:

```sh
cscli machines delete mobile
```

### 2. Make the LAPI reachable

By default the LAPI often listens on `127.0.0.1:8080` only. Make it listen on an address your phone can reach, for example `listen_uri: 0.0.0.0:8080` in `config.yaml`, or publish the port in Docker.

> **Do not expose the LAPI to the internet.** The machine credentials can add and remove bans. Reach it through a VPN (WireGuard, NetBird, Tailscale …) or from your LAN only.

### 3. Connect

Enter the LAPI URL, for example `http://192.168.1.10:8080` or `https://lapi.example.com`, together with the machine ID and password.

### More than one LAPI

Add further LAPIs under **Dashboard → profile name → Manage profiles**. Each profile has its own machine credentials and metrics URL. The app and the widgets show the active profile; background notifications check all profiles and name the profile in the notification.

## Connection notes

- **TLS:** User-installed CA certificates are trusted, so a reverse proxy with an internal CA (for example Caddy's `tls internal` or step-ca) works once its root certificate is installed on the phone.
- **Plain HTTP:** `http://` is allowed for LAN and VPN use, and the app shows a warning.
- **Auth proxies:** Don't put the LAPI behind a forward-auth proxy (Authelia, Authentik …). The machine authenticates itself.

## Manage tab

| View | Needs |
|---|---|
| Allowlists | Nothing extra; read-only (manage them with `cscli allowlists`) |
| Machines & bouncers | The LAPI's Prometheus endpoint (`prometheus.listen_addr`, usually port 6060) reachable from the phone. The LAPI API has no list of machines or bouncers. "Active" means the component sent requests between two measurements. |
| Deleting alerts | The phone's address as seen by the LAPI in `api.server.trusted_ips`. Deleting an alert also removes its decisions. |

## IP profile

Tap an active decision, use **IP profile** in an alert, or **Manage → Look up IP**. The page shows:

- whether the IP is banned (with Extend and Unban per decision, or Unban all at once), allowlisted or one of your protected IPs
- country, AS and network from the alerts, number of alerts, first and last alert, top scenarios
- the alert history, each entry opens the alert
- the menu copies the IP or opens its page in the CrowdSec CTI web app (no key needed)

### Optional: CrowdSec CTI lookup

With your own CTI API key (CrowdSec Console → Settings → CTI API Keys, stored under Settings → CrowdSec CTI) the profile can show reputation, classification, behaviours, attacks and scores from the CrowdSec network.

- Only on tap (**Look up in CTI**), never automatically – the free community key has a small monthly quota.
- Only single public IPs: private, reserved and documentation ranges and your protected IPs are never sent.
- Results are cached on the device for 24 hours.
- The key is stored encrypted with a key from the Android Keystore.

## Notifications

The LAPI cannot push to phones, so the app checks in the background every 15, 30 or 60 minutes. Every type is off until you turn it on in **Settings**:

| Type | What you get |
|---|---|
| Important scenarios | One notification per alert whose scenario contains a word from your watch list (default: `appsec`, `authelia`), with an **Unban** button |
| New decisions | One grouped notification per check with the new bans of your own agents |
| LAPI not reachable | After 3 failed checks in a row, and again when it works |
| Protect own IPs | As soon as a decision hits one of your protected IPs or ranges, once per decision, with an **Unban** button |
| Daily summary | Alerts, active decisions and top scenarios of the last 24 hours, at a time you choose |

**Quiet hours** (e.g. 22:00–07:00): notifications still arrive but without sound, vibration or pop-up. The alarm for your protected IPs always stays loud; important scenarios can stay loud too.

Bans placed from the app itself are not reported back. If the LAPI uses a private address, the app skips checks on mobile data without VPN instead of reporting the LAPI as down.

Android may delay background work to save battery. If notifications arrive late, exclude the app from battery optimization.

## Widgets

| Widget | Default size | Shows |
|---|---|---|
| CrowdSec overview | 2×2 | Active decisions, alerts of the last 24 h, top scenario |
| CrowdSec latest alerts | 4×2 | The newest alerts; tap one to open it in the app |

Widgets refresh every 30 minutes and when you tap the refresh icon. Without Wi-Fi or VPN they keep the last numbers and show a hint.

## Security

- Optional app lock (Settings → App lock): fingerprint, face or device PIN when opening (again after 1 minute in the background) and/or before every change. While it is on, notifications show no Unban button.

- The machine password is stored encrypted with a key held in the Android Keystore.
- The LAPI session token (JWT, valid for one hour) is kept in memory only and renewed automatically.
- Signing out removes the stored password.

## License

GNU General Public License v3.0, see [LICENSE](LICENSE).

Not affiliated with CrowdSec. "CrowdSec" is a trademark of its respective owner.
