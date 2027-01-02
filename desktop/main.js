// DayOS für den PC: Fenster um DayOS Web. Die Oberfläche lädt sich beim Start selbst aus dem neuesten GitHub-Release,
// das Programm muss dafür nicht neu installiert werden. Ohne Internet: zuletzt geladene bzw. mitgelieferte Version.
const { app, BrowserWindow, shell, net, session, dialog, Menu, clipboard } = require('electron')
const fs = require('fs'), path = require('path'), os = require('os'), { spawn } = require('child_process')

const WEB_URL = 'https://github.com/dayplayer100-boop/DayOS/releases/latest/download/DayOS-Web.html'
const dir = () => app.getPath('userData')
const cache = () => path.join(dir(), 'DayOS-Web.html')
const winFile = () => path.join(dir(), 'fenster.json')
let win, hub

function page() { return fs.existsSync(cache()) ? cache() : path.join(__dirname, 'app.html') }

/** Neueste Oberfläche holen; true = neue Version gespeichert. */
async function update() {
  try {
    const r = await net.fetch(WEB_URL, { cache: 'no-store', signal: AbortSignal.timeout(15000) })
    if (!r.ok) return false
    const html = await r.text()
    if (!html.includes('<html') || !html.includes('DayOS')) return false
    if (fs.existsSync(cache()) && fs.readFileSync(cache(), 'utf8') === html) return false
    fs.writeFileSync(cache(), html); return true
  } catch { return false }
}

/** Neue Oberfläche während des Betriebs: nachfragen und neu laden (Einstellungen bleiben erhalten). */
let uiAsk = false
async function ui(manual) {
  if (uiAsk || !(await update()) || !win) return false
  uiAsk = true
  const { response } = await dialog.showMessageBox(win, { type: 'info', title: 'DayOS Update', buttons: ['Jetzt neu laden', 'Später'], defaultId: 0, cancelId: 1,
    message: 'Neue DayOS-Oberfläche geladen', detail: 'Einstellungen, Layouts und Zeichnungen bleiben erhalten. „Später“ = beim nächsten Start oder mit F5.' })
  uiAsk = false; if (response === 0) win.loadFile(page())
  return true
}

// ---------- Programm-Update: neues Setup aus dem neuesten Release, Nachfrage im Programm, stille Installation + Neustart ----------
const API = 'https://api.github.com/repos/dayplayer100-boop/DayOS/releases/latest'
let asked = '', busy = false, lastCheck = 0
const build = v => +(String(v).match(/^v?\d+\.(\d+)/) || [])[1] || 0      // v1.57 bzw. 1.57.0 → 57

async function checkProgram(manual) {
  if (busy) return 'läuft'
  if (!app.isPackaged || process.platform !== 'win32') return 'nur im installierten Windows-Programm'
  if (manual) asked = ''
  lastCheck = Date.now(); let inst = false, pw = null
  try {
    const r = await net.fetch(API, { cache: 'no-store', headers: { 'User-Agent': 'DayOS-PC', Accept: 'application/vnd.github+json' }, signal: AbortSignal.timeout(15000) })
    if (!r.ok) return 'GitHub nicht erreichbar (' + r.status + ')'
    const rel = await r.json(), a = (rel.assets || []).find(x => x.name === 'DayOS-PC-Setup.exe')
    if (!a || build(rel.tag_name) <= build(app.getVersion())) {
      if (manual && win) dialog.showMessageBox(win, { type: 'info', title: 'DayOS Update', message: `DayOS ist aktuell (v${app.getVersion().replace(/\.0$/, '')}).` })
      return 'aktuell'
    }
    if (asked === rel.tag_name || !win) return 'später gewählt'
    asked = rel.tag_name; busy = true
    const { response } = await dialog.showMessageBox(win, { type: 'info', title: 'DayOS Update', buttons: ['Jetzt installieren', 'Später'], defaultId: 0, cancelId: 1,
      message: `Update verfügbar: DayOS ${rel.tag_name}`, detail: `Installiert: v${app.getVersion().replace(/\.0$/, '')}\nDas Update wird geladen, installiert und DayOS startet danach neu.` })
    if (response !== 0) { busy = false; return 'später gewählt' }
    inst = true
    const file = path.join(os.tmpdir(), `DayOS-PC-Setup-${rel.tag_name}.exe`)
    const d = await net.fetch(a.browser_download_url)
    if (!d.ok) throw new Error('Download ' + d.status)
    const total = +d.headers.get('content-length') || a.size || 0, out = fs.createWriteStream(file), rd = d.body.getReader()
    let got = 0, shown = -1
    pw = progWin(rel.tag_name)
    for (;;) {
      const { done, value } = await rd.read(); if (done) break; out.write(Buffer.from(value)); got += value.length
      if (total && win) win.setProgressBar(got / total)
      const pc = total ? Math.floor(got / total * 100) : -1
      if (pc !== shown && !pw.isDestroyed()) { shown = pc; pw.webContents.executeJavaScript(`set(${pc},${got},${total})`).catch(() => {}) }
    }
    if (!pw.isDestroyed()) pw.webContents.executeJavaScript('done()').catch(() => {})
    await new Promise((ok, no) => { out.on('error', no); out.end(ok) })
    if (total && got < total) throw new Error('Download unvollständig')
    spawn(file, ['/S', '--force-run'], { detached: true, stdio: 'ignore' }).unref()   // NSIS still installieren, danach DayOS neu starten
    app.quit()
  } catch (e) {
    busy = false; if (win) win.setProgressBar(-1); if (pw && !pw.isDestroyed()) pw.close()
    if (manual && !inst && win) dialog.showMessageBox(win, { type: 'warning', title: 'DayOS Update', message: 'Update-Prüfung fehlgeschlagen', detail: String(e.message || e) })
    return 'Fehler: ' + (e.message || e)
    if (inst && win) dialog.showMessageBox(win, { type: 'warning', title: 'DayOS Update', message: 'Update fehlgeschlagen', detail: String(e.message || e) + '\nNeuer Versuch beim nächsten Start.' })
  }
}

/** Kleines Fenster mit Fortschritt in Prozent während das Update lädt. */
function progWin(tag) {
  const w = new BrowserWindow({ width: 420, height: 150, parent: win || undefined, resizable: false, minimizable: false, maximizable: false, frame: false, alwaysOnTop: true,
    backgroundColor: '#0F141B', show: true, webPreferences: { contextIsolation: true, sandbox: true } })
  const html = `<!DOCTYPE html><html><body style="margin:0;background:#0F141B;color:#E8EEF4;font:14px Segoe UI,Roboto,sans-serif;padding:18px;border:1px solid #2a3644;box-sizing:border-box;height:100vh">
  <b style="color:#F7931A">DayOS Update ${String(tag).replace(/[^\w.]/g, '')}</b><div id="t" style="margin:10px 0 8px">Lade herunter …</div>
  <div style="height:12px;background:#1A222D;border-radius:6px;overflow:hidden"><div id="b" style="height:100%;width:0;background:linear-gradient(90deg,#F7931A,#FFD54F);transition:width .2s"></div></div>
  <script>const mb=v=>(v/1048576).toFixed(1)+' MB';function set(p,g,t){document.getElementById('b').style.width=(p<0?50:p)+'%';document.getElementById('t').textContent=(p<0?'':p+' % · ')+mb(g)+(t?' von '+mb(t):'')}
  function done(){document.getElementById('b').style.width='100%';document.getElementById('t').textContent='✓ Geladen – installiere und starte neu …'}</script></body></html>`
  w.loadURL('data:text/html;charset=utf-8,' + encodeURIComponent(html))
  return w
}

/** Windows: keine eigene Titelzeile – DayOS-Kopfzeile (Logo + Watchlist-Ticker) ist die oberste Zeile, Fensterknöpfe rechts darüber. */
const TB = process.platform === 'win32' ? { titleBarStyle: 'hidden', titleBarOverlay: { color: '#000000', symbolColor: '#E8EEF4', height: 50 } } : {}
function create() {
  let b = { width: 1440, height: 900 }
  try { b = { ...b, ...JSON.parse(fs.readFileSync(winFile(), 'utf8')) } } catch {}
  win = new BrowserWindow({ ...b, ...TB, backgroundColor: '#000000', autoHideMenuBar: true, title: 'DayOS',
    webPreferences: { contextIsolation: true, sandbox: true } })
  if (b.max) win.maximize()
  win.loadFile(page())
  win.on('focus', () => { if (Date.now() - lastCheck > 3 * 60 * 1000) { checkProgram(); ui() } })   // beim Zurückkehren ins Fenster prüfen
  win.on('close', () => { try { fs.writeFileSync(winFile(), JSON.stringify({ ...win.getNormalBounds(), max: win.isMaximized() })) } catch {} })
}

/** Vela (LuxAlgo) läuft als eigenes DayOS-Fenster. Dort dürfen nur LuxAlgo und die Anmelde-Anbieter geladen werden, alles andere öffnet der Browser. */
const velaWcs = new WeakSet()
const LOGIN = /^(appleid\.apple\.com|(www|m)\.facebook\.com|discord\.com)$/
const velaOk = url => { try { const u = new URL(url); return u.protocol === 'https:' && (u.hostname === 'vela.luxalgo.com' || u.hostname === 'app.luxalgo.com' || LOGIN.test(u.hostname)) } catch { return false } }
const isVela = url => { try { return new URL(url).origin === 'https://vela.luxalgo.com' } catch { return false } }
const velaOpts = (width, height) => ({ width, height, backgroundColor: '#000000', autoHideMenuBar: true, title: 'Vela', webPreferences: { contextIsolation: true, sandbox: true } })
const isGoogle = url => { try { return /^accounts\.google\./.test(new URL(url).hostname) } catch { return false } }
const velaExt = () => path.join(dir(), 'vela-im-browser')          // gemerkt: Vela im normalen Browser statt im DayOS-Fenster
/** Google erlaubt Anmeldungen nur in echten Browsern, nicht in eingebauten → Vela auf Wunsch dort öffnen. */
async function googleLogin(wc) {
  const main = velaWin && !velaWin.isDestroyed() ? velaWin : null, w = BrowserWindow.fromWebContents(wc)
  if (w && w !== main && !w.isDestroyed()) w.close()               // leeres Anmelde-Fenster
  const r = await dialog.showMessageBox(main || win, { type: 'info', title: 'Vela', buttons: ['Vela im Browser öffnen', 'Zurück'], defaultId: 0, cancelId: 1, checkboxLabel: 'Vela künftig immer im Browser öffnen', checkboxChecked: true,
    message: 'Google-Anmeldung geht hier nicht', detail: 'Google lässt das nur in echten Browsern wie Chrome oder Edge zu.\n\nAlternative: zurück und mit „Continue with email“ und derselben E-Mail anmelden.' })
  if (r.response !== 0) return
  if (r.checkboxChecked) try { fs.writeFileSync(velaExt(), '1') } catch {}
  shell.openExternal('https://vela.luxalgo.com/chart'); if (main && !main.isDestroyed()) main.close()
}
let velaWin
function openVela(url) {
  const w = url.split('#')[1]; url = url.split('#')[0]
  if (w === 'fenster') { try { fs.unlinkSync(velaExt()) } catch {} }
  if (w === 'browser') { try { fs.writeFileSync(velaExt(), '1') } catch {} }
  if (fs.existsSync(velaExt())) { shell.openExternal(url); return }
  if (velaWin && !velaWin.isDestroyed()) { if (velaWin.isMinimized()) velaWin.restore(); velaWin.focus(); return }
  velaWin = new BrowserWindow(velaOpts(1400, 880))
  velaWcs.add(velaWin.webContents)
  velaWin.loadURL(url).catch(() => {})
}

function contextItems(p) {
  const f = p.editFlags || {}, m = []
  if (p.isEditable) m.push({ role: 'undo', label: 'Rückgängig', enabled: !!f.canUndo }, { type: 'separator' },
    { role: 'cut', label: 'Ausschneiden', enabled: !!f.canCut }, { role: 'copy', label: 'Kopieren', enabled: !!f.canCopy },
    { role: 'paste', label: 'Einfügen', enabled: !!f.canPaste }, { type: 'separator' }, { role: 'selectAll', label: 'Alles auswählen', enabled: !!f.canSelectAll })
  else if (p.selectionText && p.selectionText.trim()) m.push({ role: 'copy', label: 'Kopieren' })
  if (/^https?:/.test(p.linkURL || '')) m.push(...(m.length ? [{ type: 'separator' }] : []), { label: 'Link kopieren', click: () => clipboard.writeText(p.linkURL) })
  return m
}

// Für jedes Fenster (Hauptfenster + weitere DayOS-Fenster): Links extern öffnen, F11 Vollbild, F5 neu laden
app.on('web-contents-created', (_, wc) => {
  wc.setWindowOpenHandler(({ url, features }) => {
    if (url.startsWith('file:')) {
      // Lage aus dem Layout (left/top/width/height) übernehmen → Fenster öffnet auf dem gespeicherten Monitor
      const f = {}; String(features || '').split(',').forEach(kv => { const [k, v] = kv.split('='); if (k && v && /^-?\d+$/.test(v.trim())) f[k.trim()] = +v.trim() })
      const o = { width: f.width || 1440, height: f.height || 900, ...TB, backgroundColor: '#000000', autoHideMenuBar: true, title: 'DayOS', webPreferences: { contextIsolation: true, sandbox: true } }
      if (f.left != null && f.top != null) { o.x = f.left; o.y = f.top }
      return { action: 'allow', overrideBrowserWindowOptions: o }
    }
    if (velaWcs.has(wc) && isGoogle(url)) { googleLogin(wc); return { action: 'deny' } }
    if (velaWcs.has(wc) && (velaOk(url) || url === 'about:blank')) return { action: 'allow', overrideBrowserWindowOptions: velaOpts(560, 760) }   // Anmelde-Fenster
    if (isVela(url) && wc.getURL().startsWith('file:')) { openVela(url); return { action: 'deny' } }
    if (/^https?:/.test(url)) shell.openExternal(url)
    return { action: 'deny' }
  })
  wc.on('did-create-window', w => { if (velaWcs.has(wc)) velaWcs.add(w.webContents) })
  wc.on('will-redirect', (e, url, _, mainFrame) => { if (mainFrame && velaWcs.has(wc) && isGoogle(url)) { e.preventDefault(); googleLogin(wc) } })
  wc.on('will-navigate', (e, url) => { if (velaWcs.has(wc) && isGoogle(url)) { e.preventDefault(); googleLogin(wc); return } if (velaWcs.has(wc) && velaOk(url)) return; if (/^https?:/.test(url)) { e.preventDefault(); shell.openExternal(url) } })
  // Rechtsklick: in Textfeldern Ausschneiden/Kopieren/Einfügen, auf markiertem Text Kopieren, auf Links Link kopieren.
  // Eigene Menüs der Oberfläche (Chart, Ticker …) unterdrücken dieses Ereignis und bleiben wie sie sind.
  wc.on('context-menu', (_, p) => {
    const m = contextItems(p), w = BrowserWindow.fromWebContents(wc)
    if (m.length && w) Menu.buildFromTemplate(m).popup({ window: w })
  })
  wc.on('before-input-event', (e, i) => {
    const w = BrowserWindow.fromWebContents(wc)
    if (i.type !== 'keyDown' || !w) return
    if (i.key === 'F11') { w.setFullScreen(!w.isFullScreen()); e.preventDefault() }
    if (i.key === 'F5') { if (w === win) win.loadFile(page()); else wc.reload(); e.preventDefault() }
  })
})

/** Knopf „In DayOS öffnen“ aus Telegram: dayos://sk/BTC → SK-Bot mit diesem Coin. Nur Buchstaben und Ziffern werden angenommen. */
const coinFrom = argv => (argv.map(a => /^dayos:\/\/sk\/([A-Z0-9]{2,10})\/?$/i.exec(a)).find(Boolean) || [])[1]
function openCoin(argv) {
  const c = coinFrom(argv); if (!c || !win) return
  const go = () => win.webContents.executeJavaScript(`typeof skbOeffne=="function"&&skbOeffne("${c.toUpperCase()}")`).catch(() => {})
  if (win.webContents.isLoading()) win.webContents.once('did-finish-load', go); else go()
}

if (!app.requestSingleInstanceLock()) app.quit()
else {
  app.on('second-instance', (_, argv) => { if (win) { if (win.isMinimized()) win.restore(); win.focus(); openCoin(argv) } })
  if (app.isPackaged) app.setAsDefaultProtocolClient('dayos')
  app.whenReady().then(async () => {
    Menu.setApplicationMenu(null)                                         // kein Menü: Alt bleibt frei für den Magnet im Chart
    // Ein einziger Header-Filter (Electron nutzt nur den zuletzt gesetzten):
    // 1) Börsen ohne CORS-Freigabe (OKX, Bybit, BingX, Kraken, Yahoo/CME …) lesbar machen – nur diese Hosts, nur lesen
    // 2) Web-Tabs (z. B. CoinGlass-Heatmap): Einbetten erlauben – nur eingebettete Seiten (subFrame), nie das Hauptfenster
    const CORS = ['www.okx.com', 'api.bybit.com', 'open-api.bingx.com', 'api.kraken.com', 'query1.finance.yahoo.com', 'api-pub.bitfinex.com', 'api.coinbase.com', 'api.coingecko.com']
    session.defaultSession.webRequest.onHeadersReceived({ urls: ['https://*/*'] }, (d, cb) => {
      let host = ''; try { host = new URL(d.url).hostname } catch {}
      const cors = CORS.includes(host), frame = d.resourceType === 'subFrame'
      if (!cors && !frame) return cb({})
      const h = d.responseHeaders || {}
      for (const k of Object.keys(h)) {
        const l = k.toLowerCase()
        if (cors && l.startsWith('access-control-allow-')) delete h[k]
        else if (frame && l === 'x-frame-options') delete h[k]
        else if (frame && l === 'content-security-policy') h[k] = h[k].map(v => v.replace(/frame-ancestors[^;]*;?/gi, ''))
      }
      if (cors) h['Access-Control-Allow-Origin'] = ['*']
      cb({ responseHeaders: h })
    })
    // PC-Hub: Sync-Zentrale für Handy/Tablet im WLAN + gebündelte Live-Marktdaten (Port 8787)
    try { hub = await require('./hub/server').createHub({ dir: path.join(dir(), 'hub'), port: 8787, version: app.getVersion(), onUpdate: async () => { const n = await ui(true); return { program: await checkProgram(true), ui: n } }, log: (...a) => console.log('[hub]', ...a) }) }
    catch (e) { console.error('[hub] Start fehlgeschlagen:', e.message) }
    create()
    if (await update() && win) await win.loadFile(page()).catch(() => {}) // beim Start: neue Version sofort zeigen
    openCoin(process.argv)
    setInterval(() => ui(), 10 * 60 * 1000)                               // Oberfläche: alle 10 min, bei neuer Version nachfragen
    setTimeout(checkProgram, 10000); setInterval(checkProgram, 10 * 60 * 1000)   // Programm-Update: nach 10 s, dann alle 10 min
  })
  app.on('window-all-closed', () => app.quit())
  app.on('before-quit', () => { if (hub) hub.close() })
}
