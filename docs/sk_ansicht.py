#!/usr/bin/env python3
"""Übernimmt die SK-Bot-Ansicht aus web/index.html nach app/src/main/assets/sk.html (Handy und Tablet zeigen dieselbe Ansicht wie der PC).
Nach jeder Änderung am Block SK-ANSICHT ausführen: python3 docs/sk_ansicht.py"""
import os, re
R = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')
s = open(os.path.join(R, 'web/index.html'), encoding='utf-8').read()
block = s[s.index('// SK-ANSICHT-ANFANG'):s.index('// SK-ANSICHT-ENDE')]
zeile = lambda a: next(l for l in s.split('\n') if l.startswith(a))
css = re.search(r'#skbW\{.*?(?=#skbM\{)', s).group(0)
html = '''<!DOCTYPE html><html lang="de"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><style>
:root{--bg:#000;--card:#0F141B;--line:#1A222D;--ink:#E8EEF4;--mut:#7F8C9B;--up:#00E676;--dn:#FF1744;--acc:#F7931A}
*{box-sizing:border-box}body{margin:0;padding:0 16px 24px;background:#000;color:var(--ink);font:14px Roboto,sans-serif;-webkit-tap-highlight-color:transparent}
.tile{background:linear-gradient(#18222F,#0E1621);border:1px solid #243247;border-radius:14px;padding:12px 14px}.row{display:flex;justify-content:space-between;gap:10px;align-items:center}.row>b:last-child{text-align:right}.m{color:var(--mut);font-size:13px}.bar{display:flex;gap:8px;align-items:center;flex-wrap:wrap}h3{margin:20px 0 10px}
button{background:var(--card);color:var(--ink);border:1px solid var(--line);border-radius:10px;padding:10px 12px;font:inherit}button.on{background:var(--acc);color:#000;font-weight:700}
''' + css + '''#skbM{display:flex;flex-direction:column;gap:8px}#skbM .tile{white-space:pre-line}#skbG canvas{height:min(62vh,520px)}
@media(max-width:600px){#skbW{flex-wrap:nowrap;overflow-x:auto}#skbW button{min-width:112px;flex:none}#skbG .bar>b{width:100%}.skbK{grid-template-columns:1fr 1fr}}
</style></head><body><div id="skbC"></div><h3>📒 Tagebuch</h3><div id="skbB"></div><h3>Letzte Meldungen</h3><div id="skbM"></div><script>
const $=i=>document.getElementById(i),S={av:"skbot"},save=()=>DayOS.merken(JSON.stringify({skbC:S.skbC,skbZ:S.skbZ})),openKey=k=>DayOS.oeffnen(k.split(":").pop());
''' + zeile('const fmt=') + '\n' + '\n'.join(re.findall(r'const (?:n2|esc)=[^\n]*?;(?=\n|const|function)', s)[:2]) + '''
// Kerzen holt die App (die Seite selbst hat keinen Netzzugriff)
const kW={};let kN=0;const kl=(ex,c,tf)=>new Promise((ok,no)=>{const i=++kN;kW[i]=[ok,no];DayOS.kerzen(i,ex,c,tf)}),kDa=(i,a)=>{const w=kW[i];delete kW[i];if(w)a?w[0](a.map(x=>({t:x[0],o:x[1],h:x[2],l:x[3],c:x[4]}))):w[1](0)};
''' + block + '''document.addEventListener("click",e=>{const q=s=>e.target.closest(s),c=q("[data-skb]"),z=q("[data-skz]"),o=q("[data-sko]");if(c){S.skbC=c.dataset.skb;save();skbShow()}else if(z){S.skbZ=+z.dataset.skz;save();skbShow()}else if(o)openKey(o.dataset.sko)});
const zeig=(d,m)=>{Object.assign(S,{skbZ:innerWidth<600?1:0},m||{});const y=scrollY;skbRender(d);scrollTo(0,y)};
</script></body></html>
'''
os.makedirs(os.path.join(R, 'app/src/main/assets'), exist_ok=True)
open(os.path.join(R, 'app/src/main/assets/sk.html'), 'w', encoding='utf-8').write(html)
