# DayOS – Indikator-Format (eigene Indikatoren)

Gilt für Web-App und PC-App (gleiche `index.html`). Android nutzt nur die eingebauten Indikatoren.
Pine Script wird **nicht** unterstützt (geplant für später).

## Hinzufügen
Chart → **ƒx Indikatoren** (oder Taste `/`) → Kategorie **Eigene**:
- **＋ Neu**: Editor mit Vorlage, **▶ Prüfen** rechnet auf den aktuellen Kerzen, **Speichern** legt ihn an.
- **📄 Datei importieren**: `.txt`, `.js` oder `.dayos` (mehrere Dateien möglich). Gleicher Name → Rückfrage, ob ersetzt wird.
- **⬇** exportiert den Quelltext als `.txt`, **🗑** löscht.

## Aufbau einer Datei
Kopfzeilen (Kommentare) + JavaScript-Funktionsrumpf:

```
// @name Mein RSI-Abstand        Pflicht, eindeutig
// @short RSI-A                  Kurzname in Legende (optional)
// @cat Momentum                 Kategorie (optional, Standard: Eigene)
// @desc Abstand RSI zu 50       Beschreibung (optional)
// @pane new                     main = im Kursfenster, new = eigenes Fenster (Standard)
// @input len 14 2 200          Name Standardwert [min] [max] → inp.len
// @plot Abstand #2E9BFF hist    Name Farbe [line|hist|dots|area]; _ im Namen = Leerzeichen
// @level 0                     waagrechte Linie (beliebig oft)
const r = ta.rsi(close, inp.len);
return [ r.map(v => v - 50) ];
```

Verfügbare Variablen: `open, high, low, close, volume, time` (Arrays, ältester Wert zuerst, `time` in Millisekunden UTC),
`inp` (Eingaben), `ta` (Hilfsfunktionen), `bars` (Kerzen-Objekte `{t,o,h,l,c,v}`).

Rückgabe: Liste mit genau einem Array pro `@plot`, jeweils so lang wie die Kerzenzahl. `NaN` = Lücke; `true/false` → 1/0.
Fehler (Syntax, falsche Länge, falsche Anzahl) werden mit Zeilen-/Plot-Angabe angezeigt, der Indikator wird dann nicht gezeichnet.

## `ta`-Funktionen
`sma, ema` (Start mit SMA wie TradingView), `rma` (Wilder), `wma, hma, stdev` (Grundgesamtheit),
`highest, lowest, change(a,n=1), tr(h,l,c), atr(h,l,c,p), rsi(a,p), crossover(a,b), crossunder(a,b)`,
`shift(a,n)` (n>0 = Vergangenheit nach rechts), `nz(a,ersatz=0)`, `add/sub/mul/div(a, b|Zahl)` (Division durch 0 → NaN).

## Bibliothek
17 Standard-Indikatoren im selben Format (Supertrend, Ichimoku, Parabolic SAR, Donchian, Keltner, HMA, VWMA, ATR,
ADX/DMI, CCI, Williams %R, MFI, OBV, Stoch RSI, Awesome Oscillator, ROC, CMF). Ihr Quelltext dient als Beispiel.

## Sicherheit
Eigener Code läuft ohne Sandbox mit den Rechten der App (Zugriff auf gespeicherte Daten möglich).
Nur Dateien aus vertrauenswürdiger Quelle importieren.
