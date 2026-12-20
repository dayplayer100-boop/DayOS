// DayOS für den PC: Fenster um DayOS Web. Die Oberfläche lädt sich beim Start selbst aus dem neuesten GitHub-Release,
// das Programm muss dafür nicht neu installiert werden. Ohne Internet: zuletzt geladene bzw. mitgelieferte Version.
const { app, BrowserWindow, shell, net, session } = require('electron')
const fs = require('fs'), path = require('path')

const URL = 'https://github.com/dayplayer100-boop/DayOS/releases/latest/download/DayOS-Web.html'
const dir = () => app.getPath('userData')
const cache = () => path.join(dir(), 'DayOS-Web.html')
const winFile = () => path.join(dir(), 'fenster.json')
let win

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

function create() {
  let b = { width: 1440, height: 900 }
  try { b = { ...b, ...JSON.parse(fs.readFileSync(winFile(), 'utf8')) } } catch {}
  win = new BrowserWindow({ ...b, backgroundColor: '#000000', autoHideMenuBar: true, title: 'DayOS',
    webPreferences: { contextIsolation: true, sandbox: true } })
  if (b.max) win.maximize()
  win.loadFile(page())
  win.webContents.setWindowOpenHandler(({ url }) => { if (/^https?:/.test(url)) shell.openExternal(url); return { action: 'deny' } })
  win.webContents.on('will-navigate', (e, url) => { if (/^https?:/.test(url)) { e.preventDefault(); shell.openExternal(url) } })
  win.webContents.on('before-input-event', (e, i) => {
    if (i.type !== 'keyDown') return
    if (i.key === 'F11') { win.setFullScreen(!win.isFullScreen()); e.preventDefault() }
    if (i.key === 'F5') { win.loadFile(page()); e.preventDefault() }
  })
  win.on('close', () => { try { fs.writeFileSync(winFile(), JSON.stringify({ ...win.getNormalBounds(), max: win.isMaximized() })) } catch {} })
}

if (!app.requestSingleInstanceLock()) app.quit()
else {
  app.on('second-instance', () => { if (win) { if (win.isMinimized()) win.restore(); win.focus() } })
  app.whenReady().then(async () => {
    // Börsen ohne CORS-Freigabe (OKX, Bybit, BingX, Kraken, Yahoo/CME) im Programm trotzdem lesbar machen – nur diese Hosts, nur lesen
    session.defaultSession.webRequest.onHeadersReceived({ urls: ['https://www.okx.com/*', 'https://api.bybit.com/*', 'https://open-api.bingx.com/*', 'https://api.kraken.com/*', 'https://query1.finance.yahoo.com/*'] }, (d, cb) => {
      const h = d.responseHeaders || {}
      for (const k of Object.keys(h)) if (k.toLowerCase().startsWith('access-control-allow-')) delete h[k]
      h['Access-Control-Allow-Origin'] = ['*']
      cb({ responseHeaders: h })
    })
    create()
    if (await update() && win) win.loadFile(page())                       // beim Start: neue Version sofort zeigen
    setInterval(() => update(), 60 * 60 * 1000)                          // danach stündlich laden, aktiv ab F5 oder Neustart
  })
  app.on('window-all-closed', () => app.quit())
}
