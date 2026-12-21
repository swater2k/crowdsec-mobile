# Privacy policy – LAPI Mobile for CrowdSec

*Last updated: 2026-12-19*

LAPI Mobile is an open-source app (GPL-3.0) for your own CrowdSec installation. The developer runs no server for it and receives no data from it.

## No collection by the developer

The app contains no analytics, no advertising, no crash reporting and no other tracking. Nothing is sent to the developer.

## Where the app connects

Only to addresses you enter or actions you trigger:

| Destination | When | What is sent |
|---|---|---|
| Your CrowdSec LAPI (URL in the profile) | When the app or its widgets and background checks load data, and when you change decisions | Machine name and password for login, your requests (e.g. ban, unban) |
| Your LAPI's metrics endpoint (if configured) | When you open *Machines & bouncers* | A plain request without credentials |
| `api.ipify.org` | Only when you tap *Add public IP* | A plain request; ipify sees your public IP address |
| `cti.api.crowdsec.net` (CrowdSec CTI) | Only when you tap *Look up in CTI*, with your own API key | The looked-up IP address and your CTI key. Private, reserved and your protected IPs are never sent. |
| `app.crowdsec.net` in your browser | Only when you choose *Open in CrowdSec CTI* | Opened in your browser; the browser's privacy rules apply |

The privacy policies of ipify and CrowdSec apply to those services.

## Stored on your device

- LAPI profiles (URL, machine name, password). Passwords are encrypted with a key from the Android Keystore.
- Your CTI API key, encrypted the same way.
- Settings (notifications, protected IPs, app lock).
- CTI results for up to 24 hours, and the state of background checks.

All of this stays on the device and is removed when you uninstall the app or clear its data. The app is excluded from Android backups.

## Permissions

- **Internet / network state:** to reach your LAPI and to skip background checks without a suitable network.
- **Notifications:** for the alerts you switch on.
- **Biometrics** (via the system dialog): only if you turn on the app lock. The app never sees your fingerprint or face.

## Contact

Questions: open an issue at https://github.com/swater2k/crowdsec-mobile/issues

---

# Datenschutzerklärung – LAPI Mobile for CrowdSec

*Stand: 19.12.2026*

LAPI Mobile ist eine Open-Source-App (GPL-3.0) für deine eigene CrowdSec-Installation. Der Entwickler betreibt dafür keinen Server und erhält keine Daten aus der App.

**Keine Erhebung durch den Entwickler:** keine Analyse, keine Werbung, keine Absturzberichte, kein Tracking.

**Verbindungen** baut die App nur zu Adressen auf, die du einträgst, oder bei Aktionen, die du auslöst: zu deiner LAPI (mit Maschinenname und Passwort), zum Metrik-Endpunkt deiner LAPI, zu `api.ipify.org` nur beim Tippen auf *Öffentliche IP hinzufügen*, zur CrowdSec CTI nur beim Tippen auf *In der CTI abfragen* mit deinem eigenen Schlüssel (private, reservierte und deine geschützten IPs werden nie gesendet) und zu `app.crowdsec.net` im Browser nur auf deinen Wunsch. Für ipify und CrowdSec gelten deren Datenschutzbestimmungen.

**Auf dem Gerät gespeichert:** LAPI-Profile (Passwörter verschlüsselt mit einem Schlüssel aus dem Android Keystore), der CTI-Schlüssel (ebenso verschlüsselt), Einstellungen, CTI-Ergebnisse bis 24 Stunden und der Status der Hintergrundprüfungen. Alles bleibt auf dem Gerät und wird beim Deinstallieren gelöscht.

**Berechtigungen:** Internet und Netzwerkstatus, Benachrichtigungen, Biometrie über den Systemdialog nur bei aktiver App-Sperre.

**Kontakt:** https://github.com/swater2k/crowdsec-mobile/issues
