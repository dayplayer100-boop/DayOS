// DayOS PC-Hub: Sync-Zentrale (LAN-WebSocket + REST) und Marktdaten-Verteiler.
// Geräte im WLAN verbinden sich mit ws://<PC-IP>:8787/ws?code=<Sync-Code>; Fenster auf dem PC über 127.0.0.1 ohne Code.
// Ohne LAN bleibt Firebase (dayos/{code}/v2) der Weg; der Hub spiegelt dorthin und liest von dort.
'use strict'
const http = require('http'), fs = require('fs'), path = require('path'), os = require('os')
const { WebSocketServer } = require('ws')
const M = require('./merge'), { KlineCache, Live, extras } = require('./market')

const FB = process.env.DAYOS_FB || 'https://dayos-cd6f8-default-rtdb.europe-west1.firebasedatabase.app'
const MAX_BODY = 4 << 20

function createHub ({ dir, port = 8787, host = '0.0.0.0', name = os.hostname(), version = '', cloud = true, log = () => {}, onUpdate = null }) {
  fs.mkdirSync(dir, { recursive: true })
  const F = n => path.join(dir, n), rd = (n, d) => { try { return JSON.parse(fs.readFileSync(F(n), 'utf8')) } catch { return d } }
  let doc = M.normalize(rd('sync-v2.json', null)), cfg = rd('hub.json', { code: '' }), keys = rd('keys.json', {})
  let saveT = null; const save = () => { clearTimeout(saveT); saveT = setTimeout(() => fs.writeFile(F('sync-v2.json'), JSON.stringify(doc), () => {}), 400) }
  const clients = new Set(), devices = {}
  const cache = new KlineCache(dir)
  const send = (c, m) => { try { if (c.ws.readyState === 1) c.ws.send(JSON.stringify(m)) } catch {} }
  const live = new Live(send)
  const stats = () => ({ type: 'devices', devices: Object.values(devices), clients: clients.size, code: !!cfg.code, cloud: cloudState, ips: ips(), port })

  // ---------- Sync ----------
  function apply (patch, from) {
    const diff = M.merge(doc, patch)
    const lost = from && M.losers(doc, patch); if (lost) send(from, { type: 'patch', doc: lost, rev: doc.rev })
    if (!diff) return null
    save(); for (const c of clients) if (c !== from && c.sync) send(c, { type: 'patch', doc: diff, rev: doc.rev })
    if (cloud) queueCloud(diff)
    return diff
  }
  const seen = c => { if (!c.dev) return; devices[c.dev] = { dev: c.dev, kind: c.kind, name: c.name, via: c.local ? 'pc' : 'lan', lastSeen: Date.now(), online: true }; for (const x of clients) if (x.local) send(x, stats()) }

  // ---------- Cloud-Spiegel (Firebase) ----------
  let cloudState = 'aus', pendPaths = {}, cloudT = null, cloudAt = 0
  const fb = (p, method = 'GET', body) => fetch(`${FB}/dayos/${cfg.code}/${p}.json`, { method, headers: { 'Content-Type': 'application/json' }, body: body && JSON.stringify(body), signal: AbortSignal.timeout(12000) })
    .then(r => { if (!r.ok) throw new Error('Firebase ' + r.status); return r.json() })
  function queueCloud (diff) { if (!cfg.code) return; Object.assign(pendPaths, M.toPaths(diff)); clearTimeout(cloudT); cloudT = setTimeout(flushCloud, 1500) }
  async function flushCloud () {
    const p = pendPaths; pendPaths = {}; if (!Object.keys(p).length || !cfg.code) return
    try { await fb('v2', 'PATCH', p); cloudState = 'ok' } catch (e) { cloudState = 'Fehler'; Object.assign(pendPaths, p, pendPaths); cloudT = setTimeout(flushCloud, 15000) }
  }
  async function pullCloud (force) {
    if (!cfg.code || !cloud) return
    try {
      const u = await fb('v2/updatedAt')
      if (!force && !(u > cloudAt)) { cloudState = 'ok'; return }
      let remote = await fb('v2')
      if (!remote) { const v1 = await fb('shared'); remote = v1 ? M.fromV1(v1) : null }  // alte Gruppe → einmal übernehmen
      cloudAt = (remote && remote.updatedAt) || u || 0
      if (remote) { const d = M.merge(doc, M.normalize(remote)); if (d) { save(); for (const c of clients) if (c.sync) send(c, { type: 'patch', doc: d, rev: doc.rev }) } }
      // Was nur der Hub hat (z. B. offline geändert), nach oben
      const all = M.toPaths(Object.assign(M.empty(), doc, { updatedAt: doc.updatedAt })); if (!remote || doc.updatedAt > cloudAt) { await fb('v2', 'PATCH', all); cloudAt = doc.updatedAt }
      cloudState = 'ok'
    } catch (e) { cloudState = 'Fehler'; log('cloud', e.message) }
  }
  // Firebase meldet Änderungen sofort (Server-Sent Events auf updatedAt); das Abfragen alle 15 s bleibt als Reserve
  let closed = false, sse = null, sseT = null
  async function listen () {
    if (closed || !cloud) return
    clearTimeout(sseT); if (sse) sse.abort(); if (!cfg.code) return
    const ac = sse = new AbortController(); let dog = null, pull = null
    const alive = () => { clearTimeout(dog); dog = setTimeout(() => ac.abort(), 75000) }     // Firebase schickt alle 30 s ein Lebenszeichen
    try {
      alive()
      const r = await fetch(`${FB}/dayos/${cfg.code}/v2/updatedAt.json`, { headers: { Accept: 'text/event-stream' }, signal: ac.signal })
      if (!r.ok) throw new Error('Firebase ' + r.status)
      const dec = new TextDecoder(); let buf = ''
      for await (const ch of r.body) {
        alive(); buf += dec.decode(ch, { stream: true }); const parts = buf.split('\n\n'); buf = parts.pop()
        for (const p of parts) { const m = p.match(/^event: put\ndata: (.*)$/m); if (m && JSON.parse(m[1]).data > cloudAt) { clearTimeout(pull); pull = setTimeout(() => pullCloud(), 200) } }
      }
    } catch (e) { if (!ac.signal.aborted) log('sse', e.message) }
    clearTimeout(dog); if (sse === ac && !closed) sseT = setTimeout(listen, 5000)
  }
  async function announce () { if (!cfg.code || !cloud) return; try { await fb('hub', 'PUT', { ips: ips(), port, name, ver: version, ts: Date.now() }) } catch {} }
  const timers = [setInterval(() => pullCloud(), 15000), setInterval(announce, 60000), setInterval(() => {
    const now = Date.now(); for (const d of Object.values(devices)) d.online = [...clients].some(c => c.dev === d.dev) || now - d.lastSeen < 30000
  }, 10000)]

  // ---------- HTTP ----------
  const isLocal = req => /^(::1|127\.|::ffff:127\.)/.test(req.socket.remoteAddress || '')
  const authed = (req, u) => isLocal(req) || (cfg.code && u.searchParams.get('code') === cfg.code)
  const out = (res, code, o) => { res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8', 'Access-Control-Allow-Origin': '*', 'Cache-Control': 'no-store' }); res.end(JSON.stringify(o)) }
  const body = req => new Promise((ok, no) => { let n = 0; const ch = []; req.on('data', d => { n += d.length; if (n > MAX_BODY) { no(new Error('zu groß')); req.destroy() } else ch.push(d) }); req.on('end', () => { try { ok(JSON.parse(Buffer.concat(ch).toString() || '{}')) } catch (e) { no(e) } }) })

  const server = http.createServer(async (req, res) => {
    const u = new URL(req.url, 'http://x')
    if (req.method === 'OPTIONS') { res.writeHead(204, { 'Access-Control-Allow-Origin': '*', 'Access-Control-Allow-Headers': 'Content-Type', 'Access-Control-Allow-Methods': 'GET,POST' }); return res.end() }
    if (u.pathname === '/health') return out(res, 200, { ok: true, name, version, schemaVersion: M.SCHEMA, rev: doc.rev })
    if (!authed(req, u)) return out(res, 401, { error: 'Sync-Code fehlt oder falsch' })
    try {
      const q = k => u.searchParams.get(k)
      switch (u.pathname) {
        case '/sync': if (req.method === 'POST') { const d = apply(await body(req), null); return out(res, 200, { rev: doc.rev, diff: d }) } return out(res, 200, doc)
        case '/devices': return out(res, 200, stats())
        case '/api/klines': { const r = await cache.get(q('ex'), q('sym'), q('tf'), Math.min(+q('limit') || 1000, 1500)); return out(res, 200, r) }
        case '/api/feargreed': return out(res, 200, await extras.feargreed())
        case '/api/calendar': return out(res, 200, await extras.calendar())
        case '/api/news': return out(res, 200, await extras.news())
        case '/api/fred': return out(res, 200, await extras.fred(keys))
        case '/api/quote': return out(res, 200, await extras.quote(keys, q('p'), q('sym')))
        case '/api/app':                                                   // Version + „Nach Updates suchen“ (nur am PC)
          if (req.method === 'POST') { if (!isLocal(req) || !onUpdate) return out(res, 403, { error: 'nur im PC-Programm' }); return out(res, 200, await onUpdate()) }
          return out(res, 200, { version, update: !!onUpdate })
        case '/api/keys':
          if (!isLocal(req)) return out(res, 403, { error: 'nur am PC' })
          if (req.method === 'POST') { const b = await body(req); for (const k of ['fred', 'finnhub', 'twelvedata']) if (typeof b[k] === 'string') { if (b[k]) keys[k] = b[k].trim(); else delete keys[k] } fs.writeFileSync(F('keys.json'), JSON.stringify(keys)) }
          return out(res, 200, Object.fromEntries(['fred', 'finnhub', 'twelvedata'].map(k => [k, keys[k] ? '••••' + keys[k].slice(-4) : ''])))
      }
      out(res, 404, { error: 'unbekannt' })
    } catch (e) { out(res, 502, { error: e.message }) }
  })

  // ---------- WebSocket ----------
  const wss = new WebSocketServer({ noServer: true, maxPayload: MAX_BODY })
  server.on('upgrade', (req, sock, head) => {
    const u = new URL(req.url, 'http://x')
    if (u.pathname !== '/ws' || !authed(req, u)) { sock.write('HTTP/1.1 401 Unauthorized\r\n\r\n'); return sock.destroy() }
    wss.handleUpgrade(req, sock, head, ws => {
      const c = { ws, local: isLocal(req), sync: false, alive: true }; clients.add(c)
      ws.on('pong', () => { c.alive = true })
      ws.on('message', raw => {
        let m; try { m = JSON.parse(raw) } catch { return }
        switch (m.type) {
          case 'config': if (c.local && typeof m.code === 'string' && /^[A-Za-z0-9_-]{0,40}$/.test(m.code) && m.code !== cfg.code) { cfg.code = m.code; fs.writeFileSync(F('hub.json'), JSON.stringify(cfg)); cloudAt = 0; pullCloud(true); announce(); listen() } send(c, stats()); break
          case 'hello': c.dev = String(m.dev || '').slice(0, 64); c.kind = M.KINDS.includes(m.kind) ? m.kind : 'phone'; c.name = String(m.name || c.kind).slice(0, 60); c.sync = true
            if (m.doc) { try { apply(m.doc, c) } catch (e) { send(c, { type: 'error', error: e.message }) } }
            send(c, { type: 'doc', doc, rev: doc.rev, hub: { name, version } }); seen(c); break
          case 'patch': try { const d = apply(m.doc, c); send(c, { type: 'ack', rev: doc.rev, id: m.id, changed: !!d }) } catch (e) { send(c, { type: 'error', error: e.message, id: m.id }) } seen(c); break
          case 'ping': send(c, { type: 'pong', t: m.t, now: Date.now() }); if (c.dev) seen(c); break
          case 'sub': if (!live.sub(c, m.ex, m.sym, m.tf)) send(c, { type: 'error', error: 'Markt nicht live über den Hub' }); break
          case 'unsub': live.unsub(c, m.key); break
          case 'devices': send(c, stats()); break
        }
      })
      ws.on('close', () => { clients.delete(c); live.unsub(c); if (c.dev && devices[c.dev]) devices[c.dev].lastSeen = Date.now(); for (const x of clients) if (x.local) send(x, stats()) })
      ws.on('error', () => {})
    })
  })
  const hb = setInterval(() => { for (const c of clients) { if (!c.alive) { c.ws.terminate(); continue } c.alive = false; try { c.ws.ping() } catch {} } }, 20000)

  return new Promise((ok, no) => {
    server.once('error', no)
    server.listen(port, host, () => { log('hub', 'läuft auf Port ' + server.address().port); pullCloud(true); announce(); listen()
      ok({ port: server.address().port, doc: () => doc, close: () => { closed = true; clearTimeout(sseT); clearTimeout(cloudT); if (sse) sse.abort(); timers.forEach(clearInterval); clearInterval(hb); live.stopAll(); for (const c of clients) c.ws.terminate(); wss.close(); return new Promise(r => server.close(r)) } }) })
  })
}

function ips () {
  const o = []; for (const l of Object.values(os.networkInterfaces())) for (const a of l || []) if (a.family === 'IPv4' && !a.internal) o.push(a.address)
  return o
}

module.exports = { createHub }
