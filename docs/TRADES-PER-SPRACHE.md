# Demo-Trades per Sprache

Du sagst Claude einen Trade → Claude legt eine Datei in den Drive-Ordner „DayOS/Trades“ → DayOS liest den Ordner jede Minute und trägt den Trade ins **Demo-Konto** ein. Es geht nie eine Order an eine Börse.

Der ganze Auftrag steht im **Dateinamen** (Inhalt egal, `text/plain`, nicht in ein Google-Dokument umwandeln):

    TRADE <Zeit> <LONG|SHORT> <COIN> SL=<Preis> [weitere Angaben]
    TRADE 2026-12-22T08:30Z LONG BTC SL=94000 TP=98000 M=10 H=10 TF=15m

| Angabe | Bedeutung | fehlt |
|---|---|---|
| Zeit | Zeitpunkt der Ansage bzw. des Einstiegs, ISO mit Zeitzone | Pflicht |
| SL | Stop-Loss | Pflicht |
| E | tatsächlicher Einstiegspreis | Kurs zur angegebenen Zeit |
| LIMIT | wartende Limit-Order (statt E) | – |
| TP | Ziel | 3R bzw. Full-TP aus dem Trade-Management |
| M / RISIKO | Margin in $ (`M=10`) oder % (`M=10%`) / Risiko in % (`RISIKO=1%`) | zuletzt benutzte Margin |
| H | Hebel 1–10 | zuletzt benutzter Hebel |
| TF, EX | Zeiteinheit, Börse (`Binance`, `Binance_Futures`, `TradFi`, `OKX`, `Bybit`, `BingX`, `Kraken`, `Kraken_Futures`, `CME`) | leer, Binance |
| REGEL | `ja` / `nein`: Setup passt zu den Regeln | keine Angabe |
| X, XT | Ausstiegspreis und -zeit (Trade ist schon zu) | Trade läuft weiter |

- Unter 3:1 fragt DayOS erst nach („Nicht eintragen“ / „Trotzdem eintragen“). Ist die App im Hintergrund, kommt eine Meldung.
- Eine Datei = ein Trade. Ändern geht nur in DayOS. Dateien älter als 7 Tage werden ignoriert.
- Einrichten: Ordner auf „Jeder mit dem Link · Betrachter“, Link in DayOS unter ⚙ → 🎙 Trades per Sprache einfügen (einmal; der Geräte-Sync verteilt ihn).
