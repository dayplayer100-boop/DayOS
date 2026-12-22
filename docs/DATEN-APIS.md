# Daten-APIs und PC-Hub (Stand 12/2026)

## Übersicht
Das PC-Programm (DayOS Master, `desktop/`) startet einen **Hub** auf Port **8787** (`desktop/hub/`).
Er ist Sync-Zentrale für Handy/Tablet im WLAN und Daten-Schicht für das PC-Fenster.
Ohne PC läuft alles wie bisher: Handy und Browser holen Kurse direkt, Abgleich über Firebase.

```
Börsen/Anbieter ──► Hub (PC, Node) ──WS/REST──► PC-Fenster (web/index.html)
                         │  ▲
                 WS (WLAN)│  │ Firebase-Spiegel (Internet, Sofort-Meldung, ca. 2–5 s)
                         ▼  │
                  Handy / Tablet (Android)
```

## Marktdaten
Kostenlos, ohne Schlüssel (nichts Geheimes in APK/Web):
- **Binance WebSocket** (Spot `stream.binance.com`, Perps `fstream.binance.com`): Kerzen + Einzeltrades (aggTrade) → Kerze tickt mit jedem Trade.
  Hub: eine Verbindung je Markt für alle Fenster/Geräte, gebündelt auf max. 10 Nachrichten/s, Verzögerung = Jetzt − Börsenzeit.
  Ausfall: Neuverbindung mit Backoff 1 s → 30 s; nach 3 Fehlschlägen **Bybit** als Ausweich-Börse (Anzeige „Hub (Bybit)“).
- **Binance / OKX / Bybit / BingX / Kraken REST**: Verlauf. Hub speichert Kerzen in `userData/hub/cache/` → ohne Internet bleibt der letzte Stand sichtbar (Hinweis „aus dem Zwischenspeicher“).
- **Yahoo Finance**: CME-Futures, ca. 10 Min verzögert (Anzeige „VERZÖGERT“).
- **Fear & Greed** (alternative.me), **Wirtschaftskalender** (Forex-Factory-Export, nfs.faireconomy.media), **Nachrichten** (RSS: Cointelegraph, CoinDesk, FXStreet). Zwischengespeichert 10–30 min.

Optional mit eigenem Schlüssel (nur im PC-Programm unter 📱 Geräte → 🔑 API-Schlüssel; gespeichert nur in `userData/hub/keys.json`, nie in Cloud/APK):
- **FRED** (Makro USA: Leitzins, CPI, Arbeitslosigkeit, 10J-Rendite, Dollar) – kostenlos auf fred.stlouisfed.org, 120 Abfragen/min.
- **Finnhub** – 60 Abfragen/min, freie Kurse teils verzögert. `GET /api/quote?p=finnhub&sym=AAPL`
- **Twelve Data** – ca. 800 Credits/Tag. `GET /api/quote?p=twelvedata&sym=EUR/USD`
- **Yahoo** ohne Schlüssel: `GET /api/quote?p=yahoo&sym=ES=F`

Nicht eingebaut: CME-Echtzeit (nur mit Börsen-Lizenz, z. B. Databento/Rithmic), Alpaca-Gesamtmarkt (kostenpflichtig).

## Hub-Schnittstelle (Port 8787)
- `127.0.0.1` ist frei; aus dem WLAN nur mit `?code=<Sync-Code>` (sonst 401). `/health` ist offen.
- REST: `/health`, `/sync` (GET Dokument / POST Änderung), `/devices`, `/api/klines?ex=&sym=&tf=&limit=`, `/api/feargreed`, `/api/calendar`, `/api/news`, `/api/fred`, `/api/quote`, `/api/keys` (nur lokal).
- WebSocket `/ws`: `hello{dev,kind,name,doc}` → `doc`; `patch{doc}` → `ack` + `patch` an alle anderen; `ping{t}` → `pong`; `sub{ex,sym,tf}` → `bar{key,bar,lat,src}`; `devices` (Geräteliste).
- Herzschlag 20 s; Clients verbinden mit Backoff neu (Web 1 s → 30 s, Android 2 s → 60 s).

## Sync-Schema v2
```
{ schemaVersion: 2, updatedAt, rev,
  settings: { "trading:ema": {t:"b", v:true, u:<ms UTC>, d:"<Gerät>"} , ... },   // alle Geräte
  profiles: { phone:{...}, tablet:{...}, desktop:{...} },                          // Aussehen je Gerät
  journal:  { items: { <id>: {v:{...}, u, d} }, del: { <id>: <ms> } },             // Löschungen als Grabstein
  demo: {v, u, d} | null }
```
- Typen `t`: b Bool, i Int, l Long, f Float, s Text, j JSON.
- Zusammenführen **pro Feld**: neuere Zeit `u` gewinnt, bei Gleichstand die größere Geräte-ID. Ein Gerät, das veraltete Werte sendet, bekommt die Gewinner zurück.
- Firebase: `dayos/<Code>/v2` (Mehrpfad-PATCH), Hub-Adresse unter `dayos/<Code>/hub`. Alte v1-Daten (`shared`) werden einmalig übernommen.
- Logik: `desktop/hub/merge.js` (Tests `desktop/test/*.test.js`), Android `SyncMerge.kt`/`Sync.kt` (Test `SyncMergeTest.kt`).

## Einrichten: PC → Tablet/Handy live
1. PC-Programm starten. Windows fragt einmal nach der Firewall → **Private Netzwerke zulassen** (Port 8787).
2. PC: oben Sync-Code eingeben → Verbinden. Kopfzeile zeigt „● Hub · n Geräte live · x ms“.
3. Handy/Tablet: Einstellungen → Sicherung → Geräte-Sync, gleicher Code. Gleiches WLAN → Hub wird über Firebase gefunden;
   sonst „🖥 PC-Adresse …“ eintragen (steht im PC unter 📱 Geräte, z. B. `192.168.1.20:8787`).
4. PC → 📱 Geräte → 🎨 Aussehen je Gerät → Tablet/Handy wählen → Farbe/Farbwelt ändern: Gerät übernimmt sofort, die Vorschau zeigt es in Gerätegröße.
   Auto-Sync aus → Änderungen sammeln und mit „⬆ An Geräte senden“ übertragen.
