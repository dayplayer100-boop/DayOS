// DayOS Sync-Schema v2 – gleiche Regeln wie Sync.kt / SyncMerge.kt (Android).
// Dokument: { schemaVersion, updatedAt, rev, settings:{ "store:key": E }, profiles:{ phone|tablet|desktop: { "store:key": E } },
//             journal:{ items:{ id: {v,u,d} }, del:{ id: u } }, demo: {v,u,d} | null }
// E = { t: "b"|"i"|"l"|"f"|"s"|"j", v, u: Zeit der Änderung (ms, UTC), d: Gerät }. Pro Feld gewinnt die neueste Änderung (Gleichstand: größere Geräte-ID).
'use strict'
const SCHEMA = 2
const KINDS = ['phone', 'tablet', 'desktop']
const TYPES = new Set(['b', 'i', 'l', 'f', 's', 'j'])
const BAD_KEY = /[.$#[\]/\u0000-\u001f]/            // in Firebase-Pfaden nicht erlaubt

const empty = () => ({ schemaVersion: SCHEMA, updatedAt: 0, rev: 0, settings: {}, profiles: { phone: {}, tablet: {}, desktop: {} }, journal: { items: {}, del: {} }, demo: null })
const newer = (a, b) => !a || b.u > a.u || (b.u === a.u && String(b.d || '') > String(a.d || ''))
const okEntry = e => e && typeof e === 'object' && Number.isFinite(e.u) && e.u >= 0
const okSetting = e => okEntry(e) && TYPES.has(e.t) && 'v' in e

function mergeMap (dst, src, valid, out) {
  let n = 0
  for (const [k, e] of Object.entries(src || {})) {
    if (BAD_KEY.test(k) || !valid(e)) continue
    if (newer(dst[k], e)) { dst[k] = e; out[k] = e; n++ }
  }
  return n
}

/** Patch in Dokument einmischen (doc wird verändert). Rückgabe: nur die Felder, die gewonnen haben (null = nichts neu). */
function merge (doc, patch) {
  if (!patch || typeof patch !== 'object') return null
  if (patch.schemaVersion && patch.schemaVersion > SCHEMA) throw new Error('Neuere Schema-Version ' + patch.schemaVersion + ' – bitte DayOS aktualisieren')
  const diff = empty(); let n = 0
  n += mergeMap(doc.settings, patch.settings, okSetting, diff.settings)
  for (const k of KINDS) n += mergeMap(doc.profiles[k] || (doc.profiles[k] = {}), patch.profiles && patch.profiles[k], okSetting, diff.profiles[k])
  const pj = patch.journal || {}
  n += mergeMap(doc.journal.items, pj.items, e => okEntry(e) && e.v && typeof e.v === 'object', diff.journal.items)
  for (const [id, u] of Object.entries(pj.del || {})) {
    if (BAD_KEY.test(id) || !Number.isFinite(u)) continue
    if (!(doc.journal.del[id] >= u)) { doc.journal.del[id] = u; diff.journal.del[id] = u; n++ }
  }
  for (const [id, u] of Object.entries(doc.journal.del)) {            // Löschung schlägt ältere Fassung
    const it = doc.journal.items[id]
    if (it && it.u <= u) { delete doc.journal.items[id]; delete diff.journal.items[id] }
  }
  if (okEntry(patch.demo) && typeof patch.demo.v === 'string' && newer(doc.demo, patch.demo)) { doc.demo = patch.demo; diff.demo = patch.demo; n++ }
  if (!n) return null
  const u = maxU(diff)
  doc.updatedAt = Math.max(doc.updatedAt || 0, u); doc.rev = (doc.rev || 0) + 1
  diff.updatedAt = doc.updatedAt; diff.rev = doc.rev
  return diff
}

function maxU (d) {
  let m = 0; const f = o => { for (const e of Object.values(o || {})) m = Math.max(m, typeof e === 'number' ? e : e.u || 0) }
  f(d.settings); KINDS.forEach(k => f(d.profiles[k])); f(d.journal.items); f(d.journal.del); if (d.demo) m = Math.max(m, d.demo.u)
  return m
}

/** Felder aus dem Patch, die NICHT gewonnen haben → aktueller Stand, damit der Absender sich korrigiert. */
function losers (doc, patch) {
  const o = empty(); let n = 0
  const f = (dst, src, out) => { for (const k of Object.keys(src || {})) if (dst[k] && dst[k] !== src[k] && JSON.stringify(dst[k]) !== JSON.stringify(src[k])) { out[k] = dst[k]; n++ } }
  f(doc.settings, patch.settings, o.settings)
  for (const k of KINDS) f(doc.profiles[k], patch.profiles && patch.profiles[k], o.profiles[k])
  f(doc.journal.items, patch.journal && patch.journal.items, o.journal.items)
  for (const id of Object.keys((patch.journal && patch.journal.items) || {})) if (!doc.journal.items[id] && doc.journal.del[id]) { o.journal.del[id] = doc.journal.del[id]; n++ }
  if (patch.demo && doc.demo && JSON.stringify(doc.demo) !== JSON.stringify(patch.demo)) { o.demo = doc.demo; n++ }
  return n ? o : null
}

/** Altes Format (v1, Firebase shared/data/{store}/{key}={t,v}) nach v2 heben. */
function fromV1 (v1, dev = 'v1') {
  const doc = empty(), ts = v1 && v1.ts || 1
  for (const [st, o] of Object.entries((v1 && v1.data) || {})) for (const [k, e] of Object.entries(o || {})) if (e && TYPES.has(e.t)) doc.settings[st + ':' + k] = { t: e.t, v: e.v, u: ts, d: dev }
  return doc
}

/** Firebase-Mehrpfad-Update aus einem Diff (nur geänderte Felder, Pfade relativ zu dayos/{code}/v2). */
function toPaths (diff) {
  const p = {}
  for (const [k, e] of Object.entries(diff.settings)) p['settings/' + k] = e
  for (const kind of KINDS) for (const [k, e] of Object.entries(diff.profiles[kind])) p['profiles/' + kind + '/' + k] = e
  for (const [id, e] of Object.entries(diff.journal.items)) p['journal/items/' + id] = e
  for (const [id, u] of Object.entries(diff.journal.del)) { p['journal/del/' + id] = u; p['journal/items/' + id] = null }
  if (diff.demo) p.demo = diff.demo
  p.updatedAt = diff.updatedAt; p.schemaVersion = SCHEMA
  return p
}

/** Firebase liefert leere Objekte nicht zurück → Struktur auffüllen. */
function normalize (d) {
  const e = empty()
  if (!d || typeof d !== 'object') return e
  e.updatedAt = d.updatedAt || 0; e.rev = d.rev || 0
  e.settings = d.settings || {}; for (const k of KINDS) e.profiles[k] = (d.profiles && d.profiles[k]) || {}
  e.journal.items = (d.journal && d.journal.items) || {}; e.journal.del = (d.journal && d.journal.del) || {}; e.demo = d.demo || null
  return e
}

module.exports = { SCHEMA, KINDS, empty, merge, losers, fromV1, toPaths, normalize, newer }
