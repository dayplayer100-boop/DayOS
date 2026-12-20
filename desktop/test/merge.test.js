'use strict'
const test = require('node:test'), assert = require('node:assert')
const M = require('../hub/merge')
const S = (v, u, d = 'a', t = 'i') => ({ t, v, u, d })

test('Feldweise: neuere Änderung gewinnt, ältere wird verworfen', () => {
  const doc = M.empty()
  assert.ok(M.merge(doc, { settings: { 'home:accent': S(1, 100), 'trading:ema': S(true, 100, 'a', 'b') } }))
  const d = M.merge(doc, { settings: { 'home:accent': S(2, 90), 'trading:ema': S(false, 200, 'b', 'b') } })
  assert.strictEqual(doc.settings['home:accent'].v, 1)
  assert.strictEqual(doc.settings['trading:ema'].v, false)
  assert.deepStrictEqual(Object.keys(d.settings), ['trading:ema'])
  assert.strictEqual(doc.rev, 2)
})

test('Gleichstand: größere Geräte-ID gewinnt (auf allen Geräten gleich)', () => {
  const a = M.empty(), b = M.empty(), x = { settings: { k: S(1, 5, 'pc') } }, y = { settings: { k: S(2, 5, 'zz') } }
  M.merge(a, x); M.merge(a, y); M.merge(b, y); M.merge(b, x)
  assert.strictEqual(a.settings.k.v, 2); assert.strictEqual(b.settings.k.v, 2)
})

test('Nichts Neues → null, Revision bleibt', () => {
  const doc = M.empty(); M.merge(doc, { settings: { k: S(1, 5) } })
  assert.strictEqual(M.merge(doc, { settings: { k: S(1, 5) } }), null); assert.strictEqual(doc.rev, 1)
})

test('Profile je Gerät getrennt', () => {
  const doc = M.empty()
  M.merge(doc, { profiles: { phone: { 'home:accent': S(1, 1) }, tablet: { 'home:accent': S(2, 1) } } })
  assert.strictEqual(doc.profiles.phone['home:accent'].v, 1); assert.strictEqual(doc.profiles.tablet['home:accent'].v, 2)
})

test('Journal: Einträge je ID, Löschung schlägt ältere Fassung, neuere Fassung überlebt', () => {
  const doc = M.empty()
  M.merge(doc, { journal: { items: { 1: { v: { id: 1, note: 'a' }, u: 10 }, 2: { v: { id: 2 }, u: 10 } } } })
  M.merge(doc, { journal: { del: { 1: 20 } } })
  assert.ok(!doc.journal.items[1]); assert.ok(doc.journal.items[2])
  M.merge(doc, { journal: { items: { 1: { v: { id: 1, note: 'alt' }, u: 15 } } } })
  assert.ok(!doc.journal.items[1], 'ältere Fassung kommt nicht zurück')
  M.merge(doc, { journal: { items: { 1: { v: { id: 1, note: 'neu' }, u: 30 } } } })
  assert.strictEqual(doc.journal.items[1].v.note, 'neu')
})

test('Ungültiges wird ignoriert, neuere Schema-Version abgelehnt', () => {
  const doc = M.empty()
  assert.strictEqual(M.merge(doc, { settings: { 'a.b': S(1, 1), c: { v: 1 }, d: { t: 'x', v: 1, u: 1 } } }), null)
  assert.throws(() => M.merge(doc, { schemaVersion: 99, settings: {} }))
})

test('v1 → v2 und Firebase-Pfade', () => {
  const d = M.fromV1({ ts: 7, data: { home: { accent: { t: 'i', v: 5 } } } })
  assert.deepStrictEqual(d.settings['home:accent'], { t: 'i', v: 5, u: 7, d: 'v1' })
  const doc = M.empty(), diff = M.merge(doc, { settings: { 'home:accent': S(1, 9) }, journal: { del: { 4: 9 } } })
  const p = M.toPaths(diff)
  assert.deepStrictEqual(p['settings/home:accent'], S(1, 9)); assert.strictEqual(p['journal/items/4'], null); assert.strictEqual(p.updatedAt, 9)
})

test('Verlierer: Absender bekommt den gültigen Stand zurück', () => {
  const doc = M.empty(); M.merge(doc, { settings: { k: S(2, 50, 'b') } })
  const p = { settings: { k: S(1, 40, 'a'), n: S(3, 60, 'a') } }; M.merge(doc, p)
  const l = M.losers(doc, p)
  assert.deepStrictEqual(Object.keys(l.settings), ['k']); assert.strictEqual(l.settings.k.v, 2)
})
