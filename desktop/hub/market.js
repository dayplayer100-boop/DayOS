// Marktdaten-Schicht des PC-Hubs: eine Verbindung je Markt zur Börse, verteilt an alle Fenster/Geräte.
// Alle Zeiten in ms UTC. Upstream-Adressen per Umgebungsvariable überschreibbar (Tests).
'use strict'
const fs = require('fs'), path = require('path'), WebSocket = require('ws')

const TMS = { '1m': 6e4, '5m': 3e5, '15m': 9e5, '1h': 36e5, '4h': 144e5, '1d': 864e5, '1w': 6048e5 }
const ENV = process.env
const U = {
  bnSpotWs: ENV.DAYOS_BN_SPOT_WS || 'wss://stream.binance.com:9443/stream?streams=',
  bnFutWs: ENV.DAYOS_BN_FUT_WS || 'wss://fstream.binance.com/stream?streams=',
  bySpotWs: ENV.DAYOS_BY_SPOT_WS || 'wss://stream.bybit.com/v5/public/spot',
  byFutWs: ENV.DAYOS_BY_FUT_WS || 'wss://stream.bybit.com/v5/public/linear',
  bnSpot: ENV.DAYOS_BN_SPOT || 'https://api.binance.com',
  bnFut: ENV.DAYOS_BN_FUT || 'https://fapi.binance.com',
  bybit: ENV.DAYOS_BYBIT || 'https://api.bybit.com',
  yahoo: ENV.DAYOS_YAHOO || 'https://query1.finance.yahoo.com'
}
const BY_IV = { '1m': '1', '5m': '5', '15m': '15', '1h': '60', '4h': '240', '1d': 'D', '1w': 'W' }

async function getJson (url, opt = {}) {
  const r = await fetch(url, { ...opt, headers: { 'User-Agent': 'DayOS-PC', ...(opt.headers || {}) }, signal: AbortSignal.timeout(opt.timeout || 12000) })
  if (!r.ok) throw new Error(url.split('?')[0] + ' → ' + r.status)
  return r.json()
}
async function getText (url) {
  const r = await fetch(url, { headers: { 'User-Agent': 'DayOS-PC' }, signal: AbortSignal.timeout(12000) })
  if (!r.ok) throw new Error(url.split('?')[0] + ' → ' + r.status)
  return r.text()
}

// ---------- Verlauf (REST) mit Datei-Cache: sofortiger Start, offline nutzbar ----------
async function fetchKlines (ex, sym, tf, limit) {
  if (ex === 'Binance' || ex === 'Binance Futures') {
    const base = ex === 'Binance' ? U.bnSpot + '/api/v3' : U.bnFut + '/fapi/v1'
    const a = await getJson(`${base}/klines?symbol=${sym}USDT&interval=${tf}&limit=${Math.min(limit, ex === 'Binance' ? 1000 : 1500)}`)
    return a.map(k => ({ t: +k[0], o: +k[1], h: +k[2], l: +k[3], c: +k[4], v: +k[7] }))
  }
  if (ex === 'Bybit') {
    const a = (await getJson(`${U.bybit}/v5/market/kline?category=spot&symbol=${sym}USDT&interval=${BY_IV[tf]}&limit=${Math.min(limit, 1000)}`)).result.list
    return a.map(k => ({ t: +k[0], o: +k[1], h: +k[2], l: +k[3], c: +k[4], v: +k[6] })).reverse()
  }
  if (ex === 'CME' || ex === 'Yahoo') {
    const iv = { '1m': '1m', '5m': '5m', '15m': '15m', '1h': '60m', '4h': '60m', '1d': '1d', '1w': '1wk' }[tf]
    const rg = { '1m': '5d', '5m': '1mo', '15m': '1mo', '1h': '3mo', '4h': '6mo', '1d': '5y', '1w': '10y' }[tf]
    const s = ex === 'CME' ? sym + '=F' : sym
    const r = (await getJson(`${U.yahoo}/v8/finance/chart/${encodeURIComponent(s)}?interval=${iv}&range=${rg}`)).chart.result[0], q = r.indicators.quote[0], o = []
    r.timestamp.forEach((t, i) => { if (q.close[i] != null) o.push({ t: t * 1e3, o: q.open[i], h: q.high[i], l: q.low[i], c: q.close[i], v: q.volume[i] || 0 }) })
    if (tf === '4h') { const m = new Map(); for (const k of o) { const b = Math.floor(k.t / 144e5) * 144e5, x = m.get(b); if (!x) m.set(b, { ...k, t: b }); else { x.h = Math.max(x.h, k.h); x.l = Math.min(x.l, k.l); x.c = k.c; x.v += k.v } } return [...m.values()] }
    return o
  }
  throw new Error('Börse ' + ex + ' nicht im Hub')
}

class KlineCache {
  constructor (dir, fetcher = fetchKlines) { this.fetcher = fetcher; this.dir = path.join(dir, 'cache'); fs.mkdirSync(this.dir, { recursive: true }); this.mem = new Map() }
  file (k) { return path.join(this.dir, k.replace(/[^A-Za-z0-9_-]/g, '_') + '.json') }
  read (k) { if (this.mem.has(k)) return this.mem.get(k); try { const a = JSON.parse(fs.readFileSync(this.file(k), 'utf8')); this.mem.set(k, a); return a } catch { return null } }
  write (k, a) { const b = a.slice(-1500); this.mem.set(k, b); const f = this.file(k), tmp = f + '.tmp'; fs.writeFile(tmp, JSON.stringify(b), e => { if (!e) fs.rename(tmp, f, () => {}) }) }   // atomar: nie halb geschriebene Datei
  /** Frisch holen, mit Cache zusammenführen; ohne Netz: Cache (stale=true). */
  async get (ex, sym, tf, limit = 1000) {
    const k = `${ex}_${sym}_${tf}`, old = this.read(k)
    try {
      const a = await this.fetcher(ex, sym, tf, limit)
      const m = new Map((old || []).map(b => [b.t, b])); for (const b of a) m.set(b.t, b)
      const all = [...m.values()].sort((x, y) => x.t - y.t); this.write(k, all)
      return { bars: all.slice(-limit), stale: false }
    } catch (e) {
      if (old && old.length) return { bars: old.slice(-limit), stale: true, err: e.message }
      throw e
    }
  }
}

// ---------- Live (WebSocket) mit Bündelung (100 ms) und Ausweich-Börse ----------
class Live {
  constructor (send) { this.send = send; this.subs = new Map() }    // key → {subs:Set, ws, cur, pend, lat, fails, alt, back}
  key (ex, sym, tf) { return `${ex}|${sym}|${tf}` }
  sub (client, ex, sym, tf) {
    if (!TMS[tf] || !/^[A-Z0-9]{1,20}$/.test(sym) || !(ex === 'Binance' || ex === 'Binance Futures')) return false
    const k = this.key(ex, sym, tf); let s = this.subs.get(k)
    if (!s) { s = { ex, sym, tf, subs: new Set(), ws: null, cur: null, pend: false, lat: null, fails: 0, alt: false, back: 1000, stop: false }; this.subs.set(k, s); this.open(k, s) }
    s.subs.add(client); if (s.cur) this.send(client, { type: 'bar', key: k, bar: s.cur, lat: s.lat, src: s.alt ? 'Bybit' : 'Binance' })
    return true
  }
  unsub (client, k) {
    for (const [key, s] of this.subs) if (!k || key === k) { s.subs.delete(client); if (!s.subs.size) { s.stop = true; if (s.ws) s.ws.terminate(); clearInterval(s.flush); this.subs.delete(key) } }
  }
  open (k, s) {
    if (s.stop) return
    const fut = s.ex !== 'Binance', sym = s.sym.toLowerCase() + 'usdt', iv = TMS[s.tf]
    const url = s.alt ? (fut ? U.byFutWs : U.bySpotWs) : (fut ? U.bnFutWs : U.bnSpotWs) + `${sym}@kline_${s.tf}/${sym}@aggTrade`
    const ws = s.ws = new WebSocket(url, { handshakeTimeout: 8000 })
    const upd = (b, E) => { s.cur = b; if (E) s.lat = Math.max(0, Date.now() - E); s.pend = true }
    ws.on('open', () => {
      s.fails = 0; s.back = 1000
      if (s.alt) ws.send(JSON.stringify({ op: 'subscribe', args: [`kline.${BY_IV[s.tf]}.${s.sym}USDT`, `publicTrade.${s.sym}USDT`] }))
    })
    ws.on('message', raw => {
      let m; try { m = JSON.parse(raw) } catch { return }
      if (!s.alt) {
        const d = m.data; if (!d) return
        if (d.e === 'kline') { const x = d.k; upd({ t: x.t, o: +x.o, h: +x.h, l: +x.l, c: +x.c, v: +x.q }, d.E) }
        else if (d.e === 'aggTrade' && s.cur) { const p = +d.p; if (d.T < s.cur.t || d.T >= s.cur.t + iv) return; const c = s.cur; upd({ ...c, c: p, h: Math.max(c.h, p), l: Math.min(c.l, p), v: c.v + p * d.q }, d.T) }
      } else if (m.topic && m.data) {
        if (m.topic.startsWith('kline')) { const x = m.data[m.data.length - 1]; upd({ t: +x.start, o: +x.open, h: +x.high, l: +x.low, c: +x.close, v: +x.turnover }, m.ts) }
        else if (m.topic.startsWith('publicTrade') && s.cur) for (const t of m.data) { const p = +t.p, c = s.cur; if (t.T < c.t || t.T >= c.t + iv) continue; upd({ ...c, c: p, h: Math.max(c.h, p), l: Math.min(c.l, p), v: c.v + p * t.v }, t.T) }
      }
    })
    const retry = () => {
      if (s.stop || s.ws !== ws) return
      s.fails++; if (s.fails >= 3) { s.alt = !s.alt; s.fails = 0 }          // nach 3 Fehlschlägen: Ausweich-Börse
      setTimeout(() => this.open(k, s), s.back); s.back = Math.min(s.back * 2, 30000)
    }
    ws.on('close', retry); ws.on('error', () => {})
    if (!s.flush) s.flush = setInterval(() => {                           // gebündelt: höchstens 10 Nachrichten/s je Markt
      if (!s.pend || !s.cur) return; s.pend = false
      for (const c of s.subs) this.send(c, { type: 'bar', key: k, bar: s.cur, lat: s.lat, src: s.alt ? 'Bybit' : 'Binance' })
    }, 100)
  }
  stopAll () { for (const k of [...this.subs.keys()]) { const s = this.subs.get(k); s.subs.clear(); this.unsub(null, k) } }
}

// ---------- Makro, Stimmung, Nachrichten (kostenlos; FRED/Finnhub/Twelve Data nur mit eigenem Schlüssel) ----------
const memo = new Map()
async function cached (k, ms, f) { const c = memo.get(k); if (c && Date.now() - c.t < ms) return c.v; try { const v = await f(); memo.set(k, { t: Date.now(), v }); return v } catch (e) { if (c) return c.v; throw e } }

const FEEDS = [['Cointelegraph', 'https://de.cointelegraph.com/rss'], ['CoinDesk', 'https://www.coindesk.com/arc/outboundfeeds/rss/'], ['FXStreet', 'https://www.fxstreet.com/rss/news']]
const tag = (s, t) => { const m = s.match(new RegExp(`<${t}[^>]*>([\\s\\S]*?)</${t}>`)); return m ? m[1].replace(/<!\[CDATA\[|\]\]>/g, '').replace(/<[^>]+>/g, '').replace(/&amp;/g, '&').replace(/&quot;/g, '"').replace(/&#39;/g, "'").trim() : '' }

const extras = {
  feargreed: () => cached('fng', 6e5, async () => (await getJson('https://api.alternative.me/fng/?limit=30')).data.map(d => ({ v: +d.value, txt: d.value_classification, t: +d.timestamp * 1e3 }))),
  calendar: () => cached('cal', 18e5, async () => (await getJson('https://nfs.faireconomy.media/ff_calendar_thisweek.json')).map(e => ({ t: Date.parse(e.date), title: e.title, cur: e.country, impact: e.impact, fc: e.forecast, prev: e.previous }))),
  news: () => cached('news', 3e5, async () => {
    const out = []
    await Promise.all(FEEDS.map(async ([src, url]) => { try { const x = await getText(url); for (const it of x.split('<item').slice(1, 25)) out.push({ src, title: tag(it, 'title'), link: tag(it, 'link'), t: Date.parse(tag(it, 'pubDate')) || 0 }) } catch {} }))
    return out.filter(n => n.title).sort((a, b) => b.t - a.t).slice(0, 60)
  }),
  fred: (keys, ids = ['FEDFUNDS', 'CPIAUCSL', 'UNRATE', 'DGS10', 'DTWEXBGS']) => {
    if (!keys.fred) throw new Error('FRED-Schlüssel fehlt (kostenlos auf fred.stlouisfed.org)')
    return cached('fred', 36e5, async () => Promise.all(ids.map(async id => {
      const o = (await getJson(`https://api.stlouisfed.org/fred/series/observations?series_id=${id}&api_key=${keys.fred}&file_type=json&sort_order=desc&limit=13`)).observations
      return { id, v: +o[0].value, prev: +o[1].value, yAgo: +o[o.length - 1].value, date: o[0].date }
    })))
  },
  quote: (keys, prov, sym) => {
    if (!/^[A-Za-z0-9.:^=/-]{1,20}$/.test(sym)) throw new Error('Ungültiges Symbol')
    if (prov === 'finnhub') { if (!keys.finnhub) throw new Error('Finnhub-Schlüssel fehlt'); return cached('fh' + sym, 5e3, async () => { const q = await getJson(`https://finnhub.io/api/v1/quote?symbol=${encodeURIComponent(sym)}&token=${keys.finnhub}`); return { c: q.c, d: q.dp, t: q.t * 1e3 } }) }
    if (prov === 'twelvedata') { if (!keys.twelvedata) throw new Error('Twelve-Data-Schlüssel fehlt'); return cached('td' + sym, 15e3, async () => { const q = await getJson(`https://api.twelvedata.com/quote?symbol=${encodeURIComponent(sym)}&apikey=${keys.twelvedata}`); if (q.status === 'error') throw new Error(q.message); return { c: +q.close, d: +q.percent_change, t: q.timestamp * 1e3 } }) }
    return cached('yq' + sym, 15e3, async () => { const r = (await getJson(`${U.yahoo}/v8/finance/chart/${encodeURIComponent(sym)}?interval=1d&range=5d`)).chart.result[0].meta; return { c: r.regularMarketPrice, d: (r.regularMarketPrice / r.chartPreviousClose - 1) * 100, t: r.regularMarketTime * 1e3 } })
  }
}

module.exports = { TMS, KlineCache, Live, extras, fetchKlines }
