# DayOS

Eigener Startbildschirm für das K07-Tablet: Einzel-Chart, Demo-Trading (Spielgeld, Journal, Analyse), Multi-Chart, Markt, Geteilt, Konsole, YouTube, Nacht- und Abendmodus.

## Updates
- Jeder Push auf `main` baut die App bei GitHub (Actions) und veröffentlicht `DayOS.apk` + `version.txt` als Release.
- In DayOS: ⬆ oben auf dem Startbildschirm (rot = neue Version, grün = aktuell). Der Text dort ist die Commit-Nachricht → verständlich und mit Stichpunkten schreiben.

## Einmalig nötig: zwei Secrets
Repo → Settings → Secrets and variables → Actions → New repository secret
- `DAYOS_KEYSTORE` = Inhalt von `keystore/dayos.jks.b64` (nur auf dem PC, nicht im Repo)
- `DAYOS_KEY_PASS` = Passwort aus `keystore/keystore.properties`

## Am PC installieren
`DayOS-installieren.bat` (Tablet per USB, USB-Debugging an).
