# Marktdaten-APIs (Stand 12/2026)

Eingebaut (kostenlos, ohne Schlüssel – nichts Geheimes in APK/Web):
- **Binance WebSocket** – Echtzeit-Kerzen. Spot `stream.binance.com`, Perps `fstream.binance.com` (Krypto + TradFi-Perps: Gold, Silber, Öl, Erdgas, S&P 500, Nasdaq 24/7). App: `Stream.kt`, Web: `web/index.html`.
- **Binance / OKX / Bybit / BingX / Kraken REST** – Verlauf + Ticker (wie bisher).
- **Yahoo Finance** – CME-Futures, ca. 10 Min verzögert, nur App (im Browser per CORS gesperrt).

Nicht eingebaut (Schlüssel nötig oder Einschränkung):
- **Alpaca** – kostenloses Konto: US-Aktien in Echtzeit nur über IEX (nicht der ganze Markt). Alle US-Börsen kosten ca. 99 $/Monat.
- **Finnhub** – 60 Aufrufe/min. Laut Vergleichen sind Free-Kurse teils verzögert.
- **Twelve Data** – ca. 800 Credits/Tag, deckt viele Märkte ab. Laut Vergleichen sind Free-Kurse verzögert.
- **CME-Echtzeit** – kostenlos nicht legal verfügbar (Lizenz der Börse). Bezahlt z. B. über Databento oder über den Broker / die Prop-Firma (Rithmic/Tradovate).

Ein Anbieter mit Schlüssel darf nicht in die APK. Dafür bräuchte es einen eigenen Proxy (z. B. eine Firebase Function), der den Schlüssel serverseitig hält.
