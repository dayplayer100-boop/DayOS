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

## Offene Trades steuern

    BEFEHL <Zeit> ZU <COIN|ALLE> [LONG|SHORT] [E=<Einstieg>] [TEIL=50%]
    BEFEHL <Zeit> AENDERN <COIN> [LONG|SHORT] [E=<Einstieg>] [SL=<Preis>|SL=BE] [TP=<Preis>] [LIMIT=<Preis>]

- `ZU` schließt zum Kurs der angesagten Zeit, eine wartende Limit-Order wird gelöscht. `SL=BE` = Stop auf Einstieg.
- Sind mehrere Trades im selben Coin offen, Richtung oder ungefähren Einstieg (`E=`) angeben, sonst passiert nichts.
- Rückt eine Änderung den Trade unter 3:1 (Ziel näher, Stop weiter weg), fragt DayOS erst nach.

## Regeln für Claude
- Bei jeder Ansage sofort selbst rechnen: |Ziel − Einstieg| ÷ |Einstieg − Stop|. Unter 3 → vor dem Ablegen sagen „passt nicht ins System“, das passende Ziel nennen und fragen.
- Bei Market-Orders ohne genannten Kurs geht das nur grob oder gar nicht → das sagen; DayOS prüft dann mit dem echten Kurs.
- Claude sieht nicht, was in DayOS offen ist. Ergebnis steht im Journal und unter ⚙ → 🎙 Trades per Sprache.

## Sonst
- Unter 3:1 fragt DayOS erst nach („Nicht eintragen“ / „Trotzdem eintragen“). Ist die App im Hintergrund, kommt eine Meldung.
- Eine Datei = ein Trade. Dateien älter als 7 Tage werden ignoriert.
- Einrichten: Ordner auf „Jeder mit dem Link · Betrachter“, Link in DayOS unter ⚙ → 🎙 Trades per Sprache einfügen (einmal; der Geräte-Sync verteilt ihn).
