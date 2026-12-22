# Privacy policy – LAPI Mobile for CrowdSec

*Last update: 2026-12-22*

LAPI Mobile is an open-source app (GPL-3.0) for your own CrowdSec installation. The developer has no server for this app and gets no data from it.

## No data for the developer

The app contains no analytics, no advertisements, no crash reports and no tracking.

## Connections

The app connects only to addresses that you enter, or when you tap a button:

| Destination | When | Data |
|---|---|---|
| Your CrowdSec LAPI | When the app, a widget or a background check gets data, and when you make a change | The machine name and password for the login, and your requests, for example a ban |
| The metrics endpoint of your LAPI, if you set one | When you open *Machines & bouncers* | A request without credentials |
| `api.ipify.org` | Only when you tap *Add public IP* | A request without other data. ipify sees your public IP. |
| `cti.api.crowdsec.net` (CrowdSec CTI) | Only when you tap *Get CTI data* | The IP and your CTI key. The app does not send private, reserved or protected IPs. |
| `app.crowdsec.net` | Only when you tap *Open CrowdSec CTI in the browser* | Your browser opens the page. The privacy rules of the browser apply. |

The privacy policies of ipify and CrowdSec apply to their services.

## Data on your device

- LAPI profiles: address, machine name and password. A key in the Android Keystore encrypts the passwords.
- Your CTI API key, with the same encryption.
- Settings: notifications, protected IPs and app lock.
- CTI results for a maximum of 24 hours, and the status of the background checks.

This data stays on the device. Android backups do not include it. Android deletes it when you uninstall the app or clear its data.

## Permissions

- **Internet and network state:** to connect to your LAPI, and to do no checks without an applicable network.
- **Notifications:** for the notifications that you turn on.
- **Biometrics:** only for the app lock. Android shows the dialog. The app gets no fingerprint or face data.

## Contact

For questions, open an issue: https://github.com/swater2k/crowdsec-mobile/issues

---

# Datenschutzerklärung – LAPI Mobile for CrowdSec

*Stand: 22.12.2026*

LAPI Mobile ist eine Open-Source-App (GPL-3.0) für deine eigene CrowdSec-Installation. Der Entwickler betreibt dafür keinen Server und erhält keine Daten aus der App.

**Keine Erhebung durch den Entwickler:** keine Analyse, keine Werbung, keine Absturzberichte, kein Tracking.

**Verbindungen** baut die App nur zu Adressen auf, die du einträgst, oder bei Aktionen, die du auslöst: zu deiner LAPI (mit Maschinenname und Passwort), zum Metrik-Endpunkt deiner LAPI, zu `api.ipify.org` nur beim Tippen auf *Öffentliche IP hinzufügen*, zur CrowdSec CTI nur beim Tippen auf *In der CTI abfragen* mit deinem eigenen Schlüssel (private, reservierte und deine geschützten IPs werden nie gesendet) und zu `app.crowdsec.net` im Browser nur auf deinen Wunsch. Für ipify und CrowdSec gelten deren Datenschutzbestimmungen.

**Auf dem Gerät gespeichert:** LAPI-Profile (Passwörter verschlüsselt mit einem Schlüssel aus dem Android Keystore), der CTI-Schlüssel (ebenso verschlüsselt), Einstellungen, CTI-Ergebnisse bis 24 Stunden und der Status der Hintergrundprüfungen. Alles bleibt auf dem Gerät und wird beim Deinstallieren gelöscht.

**Berechtigungen:** Internet und Netzwerkstatus, Benachrichtigungen, Biometrie über den Systemdialog nur bei aktiver App-Sperre.

**Kontakt:** https://github.com/swater2k/crowdsec-mobile/issues
