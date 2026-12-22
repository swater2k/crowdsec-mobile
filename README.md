# LAPI Mobile for CrowdSec

This is an unofficial native Android app for self-hosted [CrowdSec](https://github.com/crowdsecurity/crowdsec). The app connects directly to your CrowdSec Local API (LAPI). A dashboard, an additional server or a cloud service is not necessary.

<p>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="200" alt="Dashboard">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="200" alt="Alerts">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="200" alt="Decisions">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="200" alt="IP profile">
</p>

The screenshots show sample data. All addresses are from documentation ranges, and all names are fictional.

## Features

**Monitor**

- Dashboard for the last 24 hours, 7 days or 30 days. It shows the number of alerts, the active decisions and a chart. It also shows the top scenarios, countries, sources and networks. Tap an entry to see its alerts or its IP profile.
- List of alerts, newest first, with all details of each alert.
- Search for alerts. The LAPI filters IPs and CIDR ranges. The app filters scenarios, countries and AS names.
- IP profile with all data that your LAPI has about an IP. You can also get data from the CrowdSec CTI.
- Notifications with quiet hours.
- Two home screen widgets.

**Control**

- List of active decisions from your agents, and manual decisions.
- Add a ban or a captcha for an IP or range. The result is the same as with `cscli decisions add`.
- The app looks for the IP in your allowlists before it adds a decision. This function needs a CrowdSec version with central allowlists.
- Remove one decision, all decisions for an IP or range, or all decisions with a scenario.
- Extend a decision to 4 hours, 24 hours, 7 days or 30 days from now.
- Delete one alert, or all alerts for an IP.
- Show the allowlists, and the activity of machines and bouncers.

**Protect**

- Alarm if there is a decision for one of your protected IPs.
- App lock with fingerprint, face or device PIN.

**General**

- One profile for each LAPI. The background checks include all profiles.
- English, German, French and Spanish. On Android 13 and newer, you can set the language for each app.
- Dynamic colors and a dark theme.
- Sample data, if you do not have a LAPI. Tap **Use sample data** on the first screen.

The app does not show entries from the community blocklist (CAPI) or from third-party lists. These lists are too long for a phone.

## Installation

- **[Obtainium](https://github.com/ImranR98/Obtainium)** (recommended): Add `https://github.com/swater2k/crowdsec-mobile` as an app. Obtainium installs the APK from the GitHub releases and finds new versions.
- **Manual:** Download the APK from the [latest release](https://github.com/swater2k/crowdsec-mobile/releases/latest). Then install it.

## Requirements

- Android 8.0 (API 26) or newer
- A CrowdSec LAPI that the phone can connect to through a VPN or LAN

## Setup

### 1. Create a machine for the app

The app logs in as a machine, because bouncer API keys can only read decisions. Do this command on the LAPI host:

```sh
cscli machines add mobile --password '<a long random password>' -f /dev/null
```

With Docker:

```sh
docker exec crowdsec cscli machines add mobile --password '<a long random password>' -f /dev/null
```

> **Do not remove `-f /dev/null`.** Without this option, cscli can replace the credentials file of your agent.

To stop the access of the app, delete the machine:

```sh
cscli machines delete mobile
```

### 2. Connect the LAPI to your network

By default, the LAPI frequently listens only on `127.0.0.1:8080`. Set an address that your phone can connect to. For example, set `listen_uri: 0.0.0.0:8080` in `config.yaml`, or publish the port in Docker.

> **Do not make the LAPI available on the internet.** The machine credentials can add and remove bans. Use only a VPN (WireGuard, NetBird, Tailscale) or your LAN.

### 3. Log in

1. Enter the address of the LAPI, for example `http://192.168.1.10:8080` or `https://lapi.example.com`.
2. Enter the machine ID and the password.

### Add a second LAPI

Tap the profile name on the dashboard. Then tap **Manage profiles**. Each profile has its own credentials and its own metrics URL. The app and the widgets show the active profile. A notification contains the name of its profile.

## Connection

- **TLS:** The app accepts CA certificates that you installed on the phone. Thus you can use a reverse proxy with an internal CA, for example Caddy with `tls internal`.
- **HTTP:** The app permits `http://` for a LAN or VPN and shows a warning.
- **Proxy with a login:** Do not put the LAPI behind Authelia, Authentik or an equivalent proxy. The app cannot log in there.

## Manage

| Function | Requirement |
|---|---|
| Allowlists | None. The app cannot change allowlists. Use `cscli allowlists`. |
| Machines and bouncers | The phone must have access to the Prometheus endpoint of the LAPI (`prometheus.listen_addr`, usually port 6060). "Active" means that the component sent requests between two measurements. |
| Delete alerts | The IP of the phone must be in `api.server.trusted_ips`. The LAPI also removes the decisions of a deleted alert. |

## IP profile

To open the IP profile, tap an active decision, tap **IP profile** in an alert, or use **Manage → Find IP**. The profile shows:

- if the IP is banned, in an allowlist, or one of your protected IPs
- the country, AS and network
- the number of alerts, the first and last alert, and the top scenarios
- the related alerts

### CrowdSec CTI (optional)

The profile can also show the reputation, behaviors, attacks and scores from the CrowdSec network. For this function, you must have your own CTI API key. To get a key, open CrowdSec Console → Settings → CTI API Keys. Then add the key in the settings of the app.

- The app sends a request only when you tap **Get CTI data**. The free key has a small monthly quota.
- The app does not send ranges, private addresses, reserved addresses or your protected IPs.
- The app keeps each result on the device for 24 hours.

## Notifications

The LAPI cannot send messages to a phone. Thus the app does a check every 15, 30 or 60 minutes. All notifications are off until you turn them on in **Settings**.

| Type | Function |
|---|---|
| Important scenarios | One notification for each alert if the scenario contains one of your words (default: `appsec`, `authelia`). It has an **Unban** button. |
| New decisions | One notification for each check, with all new decisions of your agents. |
| LAPI not available | One notification after 3 failed checks, and one when the LAPI is available again. |
| Protect your IPs | One notification for each decision for one of your protected IPs or ranges. It has an **Unban** button. |
| Daily summary | The alerts, active decisions and top scenarios of the last 24 hours, at a time that you set. |

- **Quiet hours:** Notifications have no sound, vibration or pop-up. The alarm for your protected IPs always has sound. You can also permit sound for important scenarios.
- The app does not send notifications for decisions that you add in the app.
- If the LAPI has a private address and there is no Wi-Fi or VPN, the app does no check.
- Android can delay the checks to save energy. If notifications are late, turn off the battery optimization for this app.

## Widgets

| Widget | Default size | Contents |
|---|---|---|
| CrowdSec overview | 2×2 | Active decisions, alerts of the last 24 hours, top scenario |
| CrowdSec latest alerts | 4×2 | The newest alerts. Tap an alert to open it. |

The widgets get new data every 30 minutes, and when you tap the refresh icon. Without Wi-Fi or VPN, they show the last numbers and a message.

## Security

- A key in the Android Keystore encrypts the machine passwords and the CTI key.
- The app keeps the session token of the LAPI only in memory. The token is valid for one hour.
- If you remove a profile, the app also removes its password from the device.
- The app lock can ask for your fingerprint, face or device PIN when you open the app, before changes, or both. It asks again after 1 minute in the background. While the app lock is on, notifications have no Unban button.

See also the [privacy policy](PRIVACY.md).

## License

GNU General Public License v3.0, see [LICENSE](LICENSE).

This app is not a product of CrowdSec. "CrowdSec" is a trademark of its owner.
