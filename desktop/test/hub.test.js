'use strict'
const test = require('node:test'), assert = require('node:assert'), os = require('os'), fs = require('fs'), path = require('path'), http = require('http')
const WebSocket = require('ws')

// Gefälschte Binance-Endpunkte (REST + WebSocket) für reproduzierbare Tests
const fake = http.createServer((req, res) => {
  if (req.url.includes('/klines')) { const t0 = Math.floor(Date.now() / 6e4) * 6e4; res.end(JSON.stringify([[t0 - 6e4, '1', '2', '0.5', '1.5', '0', 0, '10'], [t0, '1.5', '2', '1', '1.8', '0', 0, '5']])) }
  else { res.statusCode = 404; res.end('{}') }
})
const up = new WebSocket.Server({ server: fake })
up.on('connection', ws => {
  const t0 = Math.floor(Date.now() / 6e4) * 6e4
  ws.send(JSON.stringify({ data: { e: 'kline', E: Date.now(), k: { t: t0, o: '1', h: '2', l: '1', c: '1.5', q: '10' } } }))
  let p = 1.5; const iv = setInterval(() => { p += 0.01; ws.send(JSON.stringify({ data: { e: 'aggTrade', p: String(p), q: '1', T: Date.now() } })) }, 5)
  ws.on('close', () => clearInterval(iv))
})

let hub, port, dir
test.before(async () => {
  await new Promise(r => fake.listen(0, '127.0.0.1', r)); const fp = fake.address().port
  process.env.DAYOS_BN_SPOT_WS = `ws://127.0.0.1:${fp}/stream?streams=`; process.env.DAYOS_BN_SPOT = `http://127.0.0.1:${fp}`
  dir = fs.mkdtempSync(path.join(os.tmpdir(), 'dayoshub-'))
  hub = await require('../hub/server').createHub({ dir, port: 0, host: '0.0.0.0', cloud: false }); port = hub.port
})
test.after(async () => { await hub.close(); up.close(); fake.close(); fs.rmSync(dir, { recursive: true, force: true }) })

const client = () => new Promise((ok, no) => {
  const ws = new WebSocket(`ws://127.0.0.1:${port}/ws`), q = [], wait = []
  ws.on('message', m => { const o = JSON.parse(m); const w = wait.findIndex(x => x.f(o)); if (w >= 0) wait.splice(w, 1)[0].r(o); else q.push(o) })
  ws.on('open', () => ok({ ws, send: o => ws.send(JSON.stringify(o)), next: f => { const i = q.findIndex(f); if (i >= 0) return Promise.resolve(q.splice(i, 1)[0]); return new Promise(r => wait.push({ f, r })) } }))
  ws.on('error', no)
})

test('Zwei Geräte: Änderung kommt live beim anderen an, Dokument bleibt gespeichert', async () => {
  const a = await client(), b = await client()
  a.send({ type: 'hello', dev: 'phone1', kind: 'phone', name: 'Handy' }); await a.next(o => o.type === 'doc')
  b.send({ type: 'hello', dev: 'tab1', kind: 'tablet', name: 'Tablet' }); await b.next(o => o.type === 'doc')
  const t0 = Date.now()
  a.send({ type: 'patch', id: 1, doc: { settings: { 'trading:chTheme': { t: 'i', v: 2, u: t0, d: 'phone1' } } } })
  const p = await b.next(o => o.type === 'patch')
  assert.strictEqual(p.doc.settings['trading:chTheme'].v, 2)
  assert.ok((await a.next(o => o.type === 'ack')).changed)
  const r = await (await fetch(`http://127.0.0.1:${port}/sync`)).json()
  assert.strictEqual(r.settings['trading:chTheme'].v, 2); assert.strictEqual(r.schemaVersion, 2)
  a.ws.close(); b.ws.close()
})

test('Live-Kerzen: gebündelt (≤ ~10/s), Latenz wird mitgeschickt', async () => {
  const c = await client(); c.send({ type: 'sub', ex: 'Binance', sym: 'BTC', tf: '1m' })
  const n0 = Date.now(); let n = 0, last
  while (Date.now() - n0 < 1000) { last = await c.next(o => o.type === 'bar'); n++ }
  assert.ok(n >= 3 && n <= 14, 'Nachrichten pro Sekunde: ' + n); assert.ok(last.bar.c > 1.5); assert.ok(Number.isFinite(last.lat))
  c.ws.close()
})

test('Verlauf: REST mit Cache, ohne Netz aus dem Cache', async () => {
  const r = await (await fetch(`http://127.0.0.1:${port}/api/klines?ex=Binance&sym=BTC&tf=1m&limit=10`)).json()
  assert.strictEqual(r.bars.length, 2); assert.strictEqual(r.stale, false); assert.strictEqual(r.bars[1].c, 1.8)
  const { KlineCache } = require('../hub/market')
  const f = path.join(dir, 'cache', 'Binance_BTC_1m.json')                // Cache wird asynchron geschrieben
  for (let i = 0; i < 50 && !fs.existsSync(f); i++) await new Promise(r => setTimeout(r, 20))
  const off = await new KlineCache(dir, async () => { throw new Error('offline') }).get('Binance', 'BTC', '1m', 10)
  assert.strictEqual(off.stale, true); assert.strictEqual(off.bars.length, 2)
})

test('LAN-Zugriff ohne Code wird abgelehnt (nur 127.0.0.1 ist frei)', async t => {
  const ip = Object.values(os.networkInterfaces()).flat().find(a => a && a.family === 'IPv4' && !a.internal)
  if (!ip) return t.skip('keine LAN-Adresse')
  assert.strictEqual((await fetch(`http://${ip.address}:${port}/sync`)).status, 401)
  assert.strictEqual((await fetch(`http://${ip.address}:${port}/health`)).status, 200)
})

test('Internet: Änderung aus Firebase kommt per Sofort-Meldung an (ohne 15-s-Abfrage)', async () => {
  const cp = require('child_process'), code = `
    const http = require('http'), fs = require('fs'), os = require('os'), path = require('path'), WebSocket = require('ws')
    let doc = { updatedAt: 1, schemaVersion: 2 }, es = null
    const s = http.createServer((q, r) => { if (/event-stream/.test(q.headers.accept || '')) { es = r; r.writeHead(200, { 'Content-Type': 'text/event-stream' }); return r.write('event: put\\ndata: {"path":"/","data":1}\\n\\n') }
      r.setHeader('Content-Type', 'application/json'); r.end(JSON.stringify(q.method !== 'GET' ? {} : q.url.includes('updatedAt') ? doc.updatedAt : q.url.includes('/v2') ? doc : null)) })
    s.listen(0, '127.0.0.1', async () => {
      process.env.DAYOS_FB = 'http://127.0.0.1:' + s.address().port
      const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'dayoshub-')); fs.writeFileSync(path.join(dir, 'hub.json'), '{"code":"abc"}')
      const hub = await require('./hub/server').createHub({ dir, port: 0, host: '127.0.0.1' })
      const ws = new WebSocket('ws://127.0.0.1:' + hub.port + '/ws'); let t0
      ws.on('open', () => ws.send(JSON.stringify({ type: 'hello', dev: 'pc', kind: 'desktop' })))
      ws.on('message', m => { const o = JSON.parse(m); if (o.doc && o.doc.settings && o.doc.settings['trading:crv']) { console.log('MS', Date.now() - t0); process.exit(0) } })
      setTimeout(() => { doc = { updatedAt: 5000, schemaVersion: 2, settings: { 'trading:crv': { t: 'f', v: 3, u: 5000, d: 'phone' } } }; t0 = Date.now(); es.write('event: put\\ndata: {"path":"/","data":5000}\\n\\n') }, 700)
      setTimeout(() => process.exit(1), 6000)
    })`
  const out = await new Promise(r => cp.execFile(process.execPath, ['-e', code], { cwd: path.join(__dirname, '..') }, (e, o, er) => r(o + er)))
  const ms = +(out.match(/MS (\d+)/) || [])[1]
  assert.ok(ms < 2000, 'zu langsam oder nichts angekommen: ' + out)
})
