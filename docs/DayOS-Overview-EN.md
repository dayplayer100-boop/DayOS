# DayOS – Technical Overview (for external code review)

As of 2026-12-20, release 1.5x. Repo: github.com/dayplayer100-boop/DayOS (single developer, private use).
Goal of this doc: give a reviewer enough context to judge architecture, correctness, performance and security, and suggest improvements.

## 1. What it is
- Custom Android launcher + built-in crypto/futures trading terminal. One codebase, two product flavors:
  - `tablet` → DayOS.apk, registers as HOME launcher (wall-mounted tablet).
  - `phone` → DayOS-Handy.apk, normal app.
- `web/index.html` → DayOS Web (single HTML file) for PC; PC acts as "master" that controls device layouts.
- All market data from public, keyless endpoints (no accounts, no API keys, no real order execution).

## 2. Features
Home screen
- Draggable tiles: Charts, Demo trading, Market, Morning brief, Journal, Calendar & News, Scanner, X feed (WebView), YouTube, Sync, any installed app.
- Clock + BTC mini chart, screensaver, evening/night dim mode, rotation toggle (auto/portrait/landscape).

Charts (core)
- Exchanges: Binance spot, Binance Futures (perps), OKX, Bybit, BingX, Kraken, Kraken Futures, TradFi perps (gold, oil, S&P…), 28 CME futures (Yahoo, ~10 min delayed).
- Realtime: Binance via WebSocket (OkHttp, auto-reconnect); others polled every few seconds.
- Timeframes 1m…1W, candle-close countdown, single / split / multi-chart (2×2, 1×4, 4×1, 1+3).
- Cross-exchange symbol search ("CYSUSDT", "CYS/USDT", "CYS" → list of exchanges offering it).
- Indicators: EMA, SMA, Bollinger, VWAP bands, Lorentzian classifier, RSI, MACD, Stochastic, volume, zone score (order blocks / volume profile / vector candles), Anker (anchored VWAPs, EMAs, zones), Wellenanker, custom AIO, SK sequences, liquidation heatmap, liquidation levels, live liquidations, spot vs futures CVD, sessions (Asia/London/NY), Heikin-Ashi.
- Drawing tools: lines, Fibonacci (retracement/extension), channel, 0-A-B-C, long/short position (R:R), text, brush, price alerts; OHLC magnet, loupe, undo/redo.
- Crosshair "+" menu: line, long, short, alert, demo long/short at price.
- Replay mode, pre-trade checklist (TradeCheck), CME contract info (day range, 52w range, forward curve, tick value).
- Edit mode (✎): devices may only toggle/resize overlays; moving is master-only (PC).

Demo (paper) trading
- Virtual account (start balance, maker/taker fees), market + limit orders, leverage 1–10×, SL and TP mandatory, warning below 3:1 R:R, liquidation check.
- Chart shows a position box (green TP zone, red SL zone), entry marker, live P&L in $ and R; closed trades as faded boxes.
- Limit orders: pending entry drawn as dashed orange "LIMIT" line.
- Drag in chart: SL edge, TP edge and pending limit entry (validated; worse SL is tagged "SL moved" in journal).
- Trade management (configurable template, global + per-rule on/off): default Breakeven @1R, partial 50% @2R, full TP @3R; rule kinds BE / partial (x %) / full; levels drawn as yellow lines, ✓ when hit.
- Fill logic is conservative: if SL and TP are both inside one candle, SL wins. Evaluated on 1m bars.
- Auto journal + stats by hour, weekday, symbol, mistakes, rules, drawdown, profit factor.

Sync / multi-device
- Firebase Realtime Database via REST (project `dayos-cd6f8`, europe-west1). Paths: `/dayos/<code>/shared`, `/overrides/<device>` (wins), `/devices/<device>` (heartbeat, model, version, chart size).
- Synced: chart look, indicators, favorites, drawings, alerts; master-only key `layout` (JSON `{id:{on,x,y,s}}`). Local only: tiles, rotation, journal, open symbol.
- Pairing via group code / QR (ZXing).

Updates / background
- Push to `main` → GitHub Actions builds both APKs + DayOS-Web.html → GitHub release "DayOS 1.<run>" (versionCode = 1000 + run).
- App polls GitHub releases every 10 min, downloads and installs (silent only when device owner via `AdminReceiver`), then restarts.
- Foreground service "DayOS running" (specialUse) keeps process alive; toggle in settings.

## 3. Code
- Kotlin, classic Android Views built in code (no Compose, no XML layouts). minSdk 26, targetSdk 34, Java 17. `isMinifyEnabled = false`.
- Dependencies: androidx.appcompat 1.6.1, zxing-android-embedded 4.3.0, okhttp 4.12.0. Everything else hand-written (HTTP via HttpURLConnection/OkHttp, JSON via org.json).
- Persistence: SharedPreferences only (`home`, `trading`, `split`, `demo`, `sync`, `dev`); demo account + journal stored as JSON strings.
- Permissions: INTERNET, ACCESS_NETWORK_STATE, FOREGROUND_SERVICE(+SPECIAL_USE), VIBRATE, CAMERA (QR), WRITE_SETTINGS (brightness), REQUEST_INSTALL_PACKAGES (self-update).
- Size: ~12,400 lines Kotlin in `app/src/main/java/com/dayplayer/dayos/` + 177-line web file.

Files (lines)
- `ChartView.kt` (2626) – custom View: candles, all indicator rendering, drawings, heatmaps, demo boxes + drag handles, gestures (pan/zoom/crosshair/loupe/mouse wheel).
- `TradingActivity.kt` (1654) – single chart screen: header, watchlist, tools, demo bar, search, data loading/streaming.
- `HomeActivity.kt` (1120) – launcher, tiles, clock, sync dialog. `SettingsActivity.kt` (1041) – all settings.
- `Market.kt` (504) – REST for all exchanges, symbol lists, open interest, flow. `Stream.kt` (47) – Binance WebSocket. `Cme.kt` (289) – CME contracts, front month, forward curve.
- `DemoEngine.kt` (174) – pure demo logic (no Android deps): Pos, Mgmt rules, order checks, fills, partials, close. `Demo.kt` (551) – account, order ticket, management editor, persistence, chart moves.
- `Indicators.kt` (251), `Aio.kt`, `Lux.kt`, `Sk.kt`, `TradeCheck.kt`, `Sessions.kt`, `Drawing.kt` – analytics.
- `Journal.kt`, `News.kt`, `Scanner.kt`, `Saver.kt` (screensaver, morning), `Daily.kt` (weather), `MarketActivity.kt`, `MultiChartActivity.kt`, `SplitActivity.kt`.
- `Sync.kt` (Firebase), `Updater.kt` (self-update, startup), `KeepAlive.kt`, `Sys.kt` (battery, brightness, dim mode), `AdminReceiver.kt`, `Ui.kt` / `Sheets.kt` / `Panels.kt` (UI helpers).
- `web/index.html` – lightweight-charts 5.4.0 (unpkg), Binance REST/WS, indicators, master edit mode.
- Docs: `docs/DATEN-APIS.md` (data sources), `docs/DayOS-Uebersicht.txt` (German overview).

## 4. Known weak spots (please assess)
- No automated tests (no `app/src/test`), CI only builds. DemoEngine is pure and easily unit-testable.
- Very large classes (ChartView, TradingActivity) mixing rendering, state, networking and UI.
- Firebase rules are open: anyone with project URL + group code can read/write the sync tree. No auth.
- Self-update installs APKs from GitHub releases without separate signature/checksum verification beyond Android's same-signing-key requirement.
- No R8/minification; release signing setup lives in CI.
- Mixed polling + WebSocket; possible battery/network cost on always-on tablet; threading is ad-hoc (Threads + Handler).
- Money values use Double (paper trading only, but rounding drift possible).
- Demo fills evaluated on 1m candles: intra-candle order of SL/TP/management levels is approximated (SL first, then mgmt levels by R, then TP).
- Not device-tested yet: chart drag of SL/TP/limit and management rules (logic verified by a JVM simulation only).

## 5. Review questions
- Architecture: how to split ChartView/TradingActivity with minimal churn?
- Correctness of DemoEngine (fills, partials, breakeven, liquidation, fees, R calculation).
- Rendering performance in ChartView (allocation in onDraw, caching, invalidation).
- Security of sync + self-update; cheapest meaningful hardening.
- Lifecycle/leaks: WebSocket, threads, handlers, foreground service.
- Missing features or UX issues for a trading terminal.
