#!/usr/bin/env python3
"""Build a self-contained team guide from the implemented contract and runtime templates."""
from pathlib import Path
import argparse, re, html
ROOT=Path(__file__).resolve().parents[2]
def inline(text):
    slots=[]
    def code(m):
        slots.append('<code>'+html.escape(m.group(1))+'</code>');return f'@@CODE{len(slots)-1}@@'
    text=re.sub(r'`([^`]+)`',code,text)
    text=html.escape(text)
    text=re.sub(r'\*\*(.*?)\*\*',r'<strong>\1</strong>',text)
    for i,s in enumerate(slots):text=text.replace(f'@@CODE{i}@@',s)
    return text

def render(md):
    lines=md.splitlines();out=[];toc=[];i=0
    while i<len(lines):
        line=lines[i]
        if not line.strip():i+=1;continue
        if line.startswith('```'):
            lang=line[3:].strip();body=[];i+=1
            while i<len(lines) and not lines[i].startswith('```'):body.append(lines[i]);i+=1
            out.append('<div class="code-block"><div class="code-head"><span>'+html.escape(lang or 'Example')+'</span><button type="button" class="copy">Copy</button></div><pre><code>'+html.escape('\n'.join(body))+'</code></pre></div>');i+=1;continue
        if line.startswith('# '):i+=1;continue
        if line.startswith('## '):
            label=line[3:];key=re.sub(r'[^a-z0-9]+','-',label.lower()).strip('-');toc.append((key,label));out.append(f'</section><section id="{key}"><p class="eyebrow">Implementation contract</p><h2>{html.escape(label)}</h2>');i+=1;continue
        if line.startswith('|'):
            rows=[]
            while i<len(lines) and lines[i].startswith('|'):
                cells=[c.strip() for c in lines[i].strip('|').split('|')]
                if not all(re.fullmatch(r':?-+:?',c.replace(' ','')) for c in cells):rows.append(cells)
                i+=1
            out.append('<div class="table-wrap"><table><thead><tr>'+''.join('<th>'+inline(c)+'</th>' for c in rows[0])+'</tr></thead><tbody>'+''.join('<tr>'+''.join('<td>'+inline(c)+'</td>' for c in r)+'</tr>' for r in rows[1:])+'</tbody></table></div>');continue
        if re.match(r'^\d+\. ',line) or line.startswith('- '):
            ordered=bool(re.match(r'^\d+\. ',line));tag='ol' if ordered else 'ul';items=[]
            pattern=r'^\d+\. ' if ordered else r'^- '
            while i<len(lines) and re.match(pattern,lines[i]):items.append(re.sub(pattern,'',lines[i]));i+=1
            out.append(f'<{tag}>'+''.join('<li>'+inline(t)+'</li>' for t in items)+f'</{tag}>');continue
        paragraph=[]
        while i<len(lines) and lines[i].strip() and not lines[i].startswith(('## ','```','|','- ')) and not re.match(r'^\d+\. ',lines[i]):paragraph.append(lines[i]);i+=1
        out.append('<p>'+inline(' '.join(paragraph))+'</p>')
    return '<section id="contract-intro"><p class="eyebrow">Reference API</p><h2>Compatibility and scope</h2>'+''.join(out)+'</section>',toc

def block(code,lang='bash'):
    return '<div class="code-block"><div class="code-head"><span>'+lang+'</span><button type="button" class="copy">Copy</button></div><pre><code>'+html.escape(code)+'</code></pre></div>'
CSS='\n:root{--bg:#f4f6f2;--surface:#fff;--ink:#173d2d;--text:#304d3e;--muted:#607568;--line:#dde6dc;--green:#216849;--gold:#a67b2b;--soft:#eaf2e8;--nav:#102c20}*{box-sizing:border-box}html{scroll-behavior:smooth;scroll-padding-top:28px}body{margin:0;background:var(--bg);color:var(--text);font:15px/1.75 -apple-system,BlinkMacSystemFont,"Segoe UI",Arial,sans-serif}button{font:inherit}a{color:var(--green);text-underline-offset:3px}aside{position:fixed;inset:0 auto 0 0;width:260px;background:var(--nav);padding:30px 20px;overflow:auto;color:#e6efdf}.brand{font-family:Georgia,serif;font-style:italic;font-size:29px;color:#e2c67b}.brand small{display:block;margin-top:4px;font:10px/1.5 sans-serif;text-transform:uppercase;letter-spacing:.19em;color:#a7bba6}.index-label{margin:30px 10px 10px;font-size:10px;letter-spacing:.15em;text-transform:uppercase;color:#9eb49e}nav a{display:block;padding:8px 10px;color:#c6d6c1;font-size:12px;text-decoration:none;border-radius:8px}nav a:hover,nav a.active{background:#254b36;color:#fff}.nav-footer{margin-top:25px;padding:15px 10px;border-top:1px solid #ffffff20;font-size:11px;color:#a7bba6}main{margin-left:260px;max-width:1500px;padding:38px 48px 80px}.hero{position:relative;overflow:hidden;background:radial-gradient(ellipse at right top,#52603988,transparent 65%),linear-gradient(120deg,#102d20,#244b35);border:1px solid #4a6b45;border-radius:24px;padding:40px;color:#eaf0e3;margin-bottom:28px}.hero:after{content:"";position:absolute;right:-90px;top:-110px;width:350px;height:350px;border:1px solid #d3bc7130;border-radius:50%;box-shadow:0 0 0 35px #d3bc7108;pointer-events:none}.eyebrow{font-size:10px!important;letter-spacing:.18em;text-transform:uppercase;color:var(--gold);font-weight:700;margin:0 0 10px}.hero .eyebrow{color:#dfc577}.hero h1{position:relative;font-size:clamp(29px,4vw,44px);line-height:1.15;font-weight:500;letter-spacing:-.045em;max-width:800px;margin:10px 0 18px}.hero p{max-width:760px;color:#c4d3c0}.badges{display:flex;flex-wrap:wrap;gap:8px;margin-top:24px}.badges span{padding:5px 11px;border:1px solid #d3bc7145;border-radius:999px;font-size:11px;color:#e3d5a2;background:#ffffff08}.toolbar{display:flex;flex-wrap:wrap;gap:8px;margin:20px 0}.toolbar button,.copy{padding:8px 13px;background:var(--surface);border:1px solid var(--line);border-radius:9px;color:var(--ink);cursor:pointer}.toolbar button:hover,.copy:hover{border-color:var(--gold)}section{background:var(--surface);padding:30px;border:1px solid var(--line);border-radius:20px;margin:22px 0;min-width:0}h2{font-size:25px;line-height:1.25;letter-spacing:-.035em;font-weight:600;color:var(--ink);margin:5px 0 18px}h3{font-size:17px;color:var(--ink);margin:27px 0 10px}p{margin:12px 0}li{padding-left:3px;margin:9px 0}ol,ul{padding-left:23px}code{font:12px/1.7 ui-monospace,SFMono-Regular,Consolas,monospace;background:var(--soft);padding:2px 5px;border-radius:5px;color:#194e34;overflow-wrap:anywhere}.code-block{border:1px solid #33523f;border-radius:13px;overflow:hidden;margin:18px 0;background:#10271e;color:#e2ecdd}.code-head{display:flex;justify-content:space-between;align-items:center;padding:9px 14px;background:#1b3829;font-size:10px;letter-spacing:.09em;text-transform:uppercase;color:#c6d5bc}.copy{padding:3px 9px;font-size:11px;text-transform:none;letter-spacing:0;background:#294a35;color:#e7efdf;border-color:#50674b}pre{margin:0;padding:20px;overflow:auto;max-width:100%;line-height:1.7}pre code{padding:0;background:none;color:inherit;border-radius:0;font-size:12px;white-space:pre;overflow-wrap:normal}.cards{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,240px),1fr));gap:16px;margin:20px 0}.cards article{padding:22px;border:1px solid var(--line);border-radius:15px;background:#fafbf8}.cards h3{margin:12px 0 7px}.cards p{font-size:13px;color:var(--muted)}.step{display:grid;place-items:center;width:34px;height:34px;border-radius:50%;color:var(--green);background:var(--soft);font-size:12px;font-weight:700}.callout{border-left:3px solid var(--gold);padding:16px 20px;background:#f8f5e9;border-radius:0 12px 12px 0;margin:22px 0;font-size:13px}.callout strong{color:var(--ink)}.callout p{margin:6px 0}.table-wrap{max-width:100%;overflow:auto;border:1px solid var(--line);border-radius:12px;margin:20px 0}table{width:100%;border-collapse:collapse;font-size:12px}th,td{text-align:left;padding:13px 15px;border-bottom:1px solid var(--line);vertical-align:top}th{background:var(--soft);color:var(--ink);font-size:11px;text-transform:uppercase;letter-spacing:.04em}tr:last-child td{border-bottom:0}.fine{font-size:11px;color:var(--muted)}.flow{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:8px;margin:20px 0}.flow div{border:1px solid var(--line);border-radius:12px;padding:15px;font-size:12px;background:var(--surface)}.flow strong{display:block;color:var(--ink);margin-bottom:5px}.notice{font-size:12px;color:var(--muted);padding:0 4px}.mobile-index{display:none}button:focus-visible,a:focus-visible{outline:2px solid var(--gold);outline-offset:3px}@media(min-width:1700px){main{margin-right:auto}}@media(max-width:1050px){aside{width:220px;padding:24px 14px}main{margin-left:220px;padding:25px}.flow{grid-template-columns:repeat(2,minmax(0,1fr))}}@media(max-width:760px){aside{display:none}main{margin:0;padding:16px}.hero{padding:27px 22px;border-radius:18px}section{padding:22px 18px}.mobile-index{display:block;background:var(--surface);padding:15px;border:1px solid var(--line);border-radius:12px}.mobile-index a{display:inline-block;margin:5px 10px 5px 0;font-size:12px}h2{font-size:23px}pre{padding:15px}th,td{min-width:140px;padding:11px}.cards{grid-template-columns:1fr}}@media(prefers-reduced-motion:reduce){html{scroll-behavior:auto}}@media print{aside,.toolbar,.copy,.mobile-index{display:none!important}main{margin:0;max-width:none;padding:0}.hero{background:#fff!important;color:#173d2d!important;border-color:#a7bba6;padding:24px}.hero p,.hero .eyebrow,.badges span{color:#304d3e!important}.hero:after{display:none}body{font-size:11px;background:#fff}section{border:0;border-top:1px solid #bbb;border-radius:0;padding:20px 0;margin:16px 0;break-inside:auto}h2,h3{break-after:avoid}.cards article,.callout{break-inside:avoid}pre{white-space:pre-wrap;overflow-wrap:anywhere}pre code{white-space:pre-wrap}.code-block{background:#f5f5f5!important;color:#173d2d!important;border-color:#aaa}.code-head{background:#eee!important;color:#173d2d!important}.table-wrap{overflow:visible}table{font-size:10px}th,td{min-width:0;padding:8px}a{color:inherit}a[href^=\'http\']:after{content:" (" attr(href) ")";font-size:9px}}\n\nsection,code{overflow-wrap:anywhere}pre code{overflow-wrap:normal}@media print{pre code{overflow-wrap:anywhere}}'
JS="document.querySelectorAll('.copy').forEach(button=>button.addEventListener('click',async()=>{const text=button.closest('.code-block').querySelector('pre code').textContent;try{await navigator.clipboard.writeText(text);button.textContent='Copied';setTimeout(()=>button.textContent='Copy',1500);}catch{const area=document.createElement('textarea');area.value=text;area.style.position='fixed';area.style.left='-9999px';document.body.append(area);area.select();const ok=document.execCommand('copy');area.remove();button.textContent=ok?'Copied':'Select text to copy';setTimeout(()=>button.textContent='Copy',1800);}}));const links=[...document.querySelectorAll('aside nav a')];const observer=new IntersectionObserver(entries=>{for(const e of entries)if(e.isIntersecting)links.forEach(a=>a.classList.toggle('active',a.getAttribute('href')==='#'+e.target.id));},{rootMargin:'-10% 0px -75% 0px'});document.querySelectorAll('main section').forEach(s=>observer.observe(s));"

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--output',default=str(Path.home()/'Downloads/Golden_Cement_Weighbridge_API_Setup_Guide.html'))
    args=parser.parse_args()
    body,toc=render((ROOT/'docs/weighbridge.md').read_text())
    environment=(ROOT/'scripts/weighbridge/.env.example').read_text()
    unit=(ROOT/'scripts/weighbridge/weighbridge.service.example').read_text()
    token='''TOKEN="$(curl --fail --silent --show-error "$OIDC_TOKEN_URL" \\
  --data-urlencode grant_type=client_credentials \\
  --data-urlencode "client_id=$OIDC_CLIENT_ID" \\
  --data-urlencode "client_secret=$OIDC_CLIENT_SECRET" \\
  | python3 -c 'import json,sys; print(json.load(sys.stdin)["access_token"])')"
# Use the token only in the trusted server/bridge environment.
# Never paste real secrets or staff tokens into the shared document.'''
    launch='''# Load only a trusted, locally administered configuration file:
set -a
. /etc/golden-cement/weighbridge.env
set +a
# One commissioning scan:
WB_ONCE=true python3 scripts/weighbridge/bridge.py
# Continuous operation:
python3 scripts/weighbridge/bridge.py'''
    installation='''# Use your actual deployment directory and pre-created golden-bridge account.
# Copy the trusted environment file to /etc/golden-cement/weighbridge.env.
# Set ownership so only administrators and the service account can read it.
# The example uses /opt/golden-cement as the repository root.
sudo install -m 644 scripts/weighbridge/weighbridge.service.example \\
  /etc/systemd/system/golden-weighbridge.service
sudo systemctl daemon-reload
# Activate only after the commissioning checklist is signed off:
sudo systemctl enable --now golden-weighbridge.service
sudo systemctl status golden-weighbridge.service
sudo journalctl -u golden-weighbridge.service -f
# Stop before queue maintenance:
sudo systemctl stop golden-weighbridge.service'''
    supplements='<section id="environment"><p class="eyebrow">Runtime configuration</p><h2>Environment and OAuth setup</h2><p>All values below are placeholders. Set HTTPS service URLs for the actual environment. localhost refers to the bridge host itself. Create a confidential client with service accounts enabled, browser/direct grant flows disabled, the two finance-api client roles described above, and a finance-api audience mapper. Do not reset an existing realm.</p>'+block(environment,'dotenv')+block(launch)+block(token)+'</section>'
    supplements+='<section id="service-installation"><p class="eyebrow">Deployment</p><h2>Supervised service installation</h2><p>The operating-system account and deployed repository must already exist. Keep code read-only to the service user; grant write access only to its protected state directory. Protect the environment file (for example root ownership, golden-bridge group and mode 640). The service unit creates its SQLite state directory. On non-Linux hosts use the native supervisor with the same environment and Python command.</p>'+block(unit,'ini')+block(installation)+'<p>Do not activate external polling until real credentials, vendor mapping and site acceptance checks are complete. Starting the local application does not start this external bridge.</p></section>'
    toc=[('overview','Overview')]+toc+[('environment','Environment & OAuth'),('service-installation','Service installation')]
    nav=''.join('<a href="#'+key+'">'+html.escape(label)+'</a>' for key,label in toc)
    hero='''<header class="hero" id="overview"><p class="eyebrow">Golden Cement Ghana Ltd. · Tsopoli</p><h1>Weighbridge &amp; site operations<br>API setup guide</h1><p>From scale capture to dispatch, material receipt and checked gate exit. A complete technical and operational handover for the integration team.</p><div class="badges"><span>29 November 2026</span><span>Site survey aligned</span><span>Persistent offline queue</span><span>Scoped access &amp; audit</span></div></header><div class="toolbar"><button type="button" onclick="window.print()">Print / save as PDF</button><button type="button" onclick="window.scrollTo({top:0,behavior:'smooth'})">Back to top</button></div><div class="callout"><strong>Software implemented · site commissioning still required</strong><p>The API and bridge are implemented locally. Live Tsopoli endpoints, scale/vendor access, approved operating settings and on-site acceptance remain required. This document contains no live credentials.</p></div>'''
    page='<!doctype html><html lang="en-GB"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Golden Cement — Weighbridge &amp; Site Operations API Setup Guide</title><style>'+CSS+'</style></head><body><aside><div class="brand">Golden Cement<small>Ghana Ltd. · Site integration</small></div><p class="index-label">Setup &amp; operations</p><nav aria-label="Document sections">'+nav+'</nav><div class="nav-footer">29 November 2026<br>Africa/Accra · Team handover</div></aside><main>'+hero+'<details class="mobile-index"><summary>Jump to a section</summary>'+nav+'</details>'+body+supplements+'<p class="fine">Self-contained and printable. No external assets, fonts or scripts. Rebuild from docs/weighbridge.md with scripts/weighbridge/build_guide.py.</p></main><script>'+JS+'</script></body></html>'
    output=Path(args.output).expanduser();output.parent.mkdir(parents=True,exist_ok=True);output.write_text(page)
    print('Saved:',output)

if __name__=='__main__': main()
