// DayOS für den PC: Fenster um DayOS Web. Die Oberfläche lädt sich beim Start selbst aus dem neuesten GitHub-Release,
// das Programm muss dafür nicht neu installiert werden. Ohne Internet: zuletzt geladene bzw. mitgelieferte Version.
const { app, BrowserWindow, shell, net, session, dialog } = require('electron')
const fs = require('fs'), path = require('path'), os = require('os'), { spawn } = require('child_process')

const URL = 'https://github.com/dayplayer100-boop/DayOS/releases/latest/download/DayOS-Web.html'
const dir = () => app.getPath('userData')
const cache = () => path.join(dir(), 'DayOS-Web.html')
const winFile = () => path.join(dir(), 'fenster.json')
let win, hub

function page() { return fs.existsSync(cache()) ? cache() : path.join(__dirname, 'app.html') }

/** Neueste Oberfläche holen; true = neue Version gespeichert. */
async function update() {
  try {
    const r = await net.fetch(URL, { signal: AbortSignal.timeout(15000) })
    if (!r.ok) return false
    const html = await r.text()
    if (!html.includes('<html') || !html.includes('DayOS')) return false
    if (fs.existsSync(cache()) && fs.readFileSync(cache(), 'utf8') === html) return false
    fs.writeFileSync(cache(), html); return true
  } catch { return false }
}

// ---------- Programm-Update: neues Setup aus dem neuesten Release, Nachfrage im Programm, stille Installation + Neustart ----------
const API = 'https://api.github.com/repos/dayplayer100-boop/DayOS/releases/latest'
let asked = '', busy = false
const build = v => +(String(v).match(/^v?\d+\.(\d+)/) || [])[1] || 0      // v1.57 bzw. 1.57.0 → 57

async function checkProgram() {
  if (busy || !app.isPackaged || process.platform !== 'win32') return
  let inst = false
  try {
    const r = await net.fetch(API, { headers: { 'User-Agent': 'DayOS-PC', Accept: 'application/vnd.github+json' }, signal: AbortSignal.timeout(15000) })
    if (!r.ok) return
    const rel = await r.json(), a = (rel.assets || []).find(x => x.name === 'DayOS-PC-Setup.exe')
    if (!a || build(rel.tag_name) <= build(app.getVersion()) || asked === rel.tag_name || !win) return
    asked = rel.tag_name; busy = true
    const { response } = await dialog.showMessageBox(win, { type: 'info', title: 'DayOS Update', buttons: ['Jetzt installieren', 'Später'], defaultId: 0, cancelId: 1,
      message: `Update verfügbar: DayOS ${rel.tag_name}`, detail: `Installiert: v${app.getVersion().replace(/\.0$/, '')}\nDas Update wird geladen, installiert und DayOS startet danach neu.` })
    if (response !== 0) { busy = false; return }
    inst = true
    const file = path.join(os.tmpdir(), `DayOS-PC-Setup-${rel.tag_name}.exe`)
    const d = await net.fetch(a.browser_download_url)
    if (!d.ok) throw new Error('Download ' + d.status)
    const total = +d.headers.get('content-length') || a.size || 0, out = fs.createWriteStream(file), rd = d.body.getReader()
    let got = 0
    for (;;) { const { done, value } = await rd.read(); if (done) break; out.write(Buffer.from(value)); got += value.length; if (total && win) win.setProgressBar(got / total) }
    await new Promise((ok, no) => { out.on('error', no); out.end(ok) })
    if (total && got < total) throw new Error('Download unvollständig')
    spawn(file, ['/S', '--force-run'], { detached: true, stdio: 'ignore' }).unref()   // NSIS still installieren, danach DayOS neu starten
    app.quit()
  } catch (e) {
    busy = false; if (win) win.setProgressBar(-1)
    if (inst && win) dialog.showMessageBox(win, { type: 'warning', title: 'DayOS Update', message: 'Update fehlgeschlagen', detail: String(e.message || e) + '\nNeuer Versuch beim nächsten Start.' })
  }
}

function create() {
  let b = { width: 1440, height: 900 }
  try { b = { ...b, ...JSON.parse(fs.readFileSync(winFile(), 'utf8')) } } catch {}
  win = new BrowserWindow({ ...b, backgroundColor: '#000000', autoHideMenuBar: true, title: 'DayOS',
    webPreferences: { contextIsolation: true, sandbox: true } })
  if (b.max) win.maximize()
  win.loadFile(page())
  win.on('close', () => { try { fs.writeFileSync(winFile(), JSON.stringify({ ...win.getNormalBounds(), max: win.isMaximized() })) } catch {} })
}

// Für jedes Fenster (Hauptfenster + weitere DayOS-Fenster): Links extern öffnen, F11 Vollbild, F5 neu laden
app.on('web-contents-created', (_, wc) => {
  wc.setWindowOpenHandler(({ url }) => {
    if (url.startsWith('file:')) return { action: 'allow', overrideBrowserWindowOptions: { width: 1440, height: 900, backgroundColor: '#000000', autoHideMenuBar: true, title: 'DayOS',
      webPreferences: { contextIsolation: true, sandbox: true } } }
    if (/^https?:/.test(url)) shell.openExternal(url)
    return { action: 'deny' }
  })
  wc.on('will-navigate', (e, url) => { if (/^https?:/.test(url)) { e.preventDefault(); shell.openExternal(url) } })
  wc.on('before-input-event', (e, i) => {
    const w = BrowserWindow.fromWebContents(wc)
    if (i.type !== 'keyDown' || !w) return
    if (i.key === 'F11') { w.setFullScreen(!w.isFullScreen()); e.preventDefault() }
    if (i.key === 'F5') { if (w === win) win.loadFile(page()); else wc.reload(); e.preventDefault() }
  })
})

if (!app.requestSingleInstanceLock()) app.quit()
else {
  app.on('second-instance', () => { if (win) { if (win.isMinimized()) win.restore(); win.focus() } })
  app.whenReady().then(async () => {
    // Börsen ohne CORS-Freigabe (OKX, Bybit, BingX, Kraken, Yahoo/CME) im Programm trotzdem lesbar machen – nur diese Hosts, nur lesen
    session.defaultSession.webRequest.onHeadersReceived({ urls: ['https://www.okx.com/*', 'https://api.bybit.com/*', 'https://open-api.bingx.com/*', 'https://api.kraken.com/*', 'https://query1.finance.yahoo.com/*', 'https://api-pub.bitfinex.com/*', 'https://api.coinbase.com/*', 'https://api.coingecko.com/*'] }, (d, cb) => {
      const h = d.responseHeaders || {}
      for (const k of Object.keys(h)) if (k.toLowerCase().startsWith('access-control-allow-')) delete h[k]
      h['Access-Control-Allow-Origin'] = ['*']
      cb({ responseHeaders: h })
    })
    // PC-Hub: Sync-Zentrale für Handy/Tablet im WLAN + gebündelte Live-Marktdaten (Port 8787)
    try { hub = await require('./hub/server').createHub({ dir: path.join(dir(), 'hub'), port: 8787, version: app.getVersion(), log: (...a) => console.log('[hub]', ...a) }) }
    catch (e) { console.error('[hub] Start fehlgeschlagen:', e.message) }
    create()
    if (await update() && win) win.loadFile(page())                       // beim Start: neue Version sofort zeigen
    setInterval(() => update(), 60 * 60 * 1000)                          // danach stündlich laden, aktiv ab F5 oder Neustart
    setTimeout(checkProgram, 10000); setInterval(checkProgram, 60 * 60 * 1000)   // Programm-Update: nach 10 s, dann stündlich
  })
  app.on('window-all-closed', () => app.quit())
  app.on('before-quit', () => { if (hub) hub.close() })
}
