// End-to-end check of the packaged Windows app: real OS mouse clicks, the real embedded
// libVLC window, and local test streams. Run it on Windows after `npm run build:win`:
//   node tests-e2e/windows-app.mjs <4Kings TV.exe> <ffmpeg.exe>
// jsdom/Chromium-only tests cannot see the native video window, which once swallowed clicks.
import { spawn, execFileSync } from 'node:child_process';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';

const [exe, ffmpeg] = process.argv.slice(2);
const work = fs.mkdtempSync(path.join(os.tmpdir(), 'fourkings-e2e-'));
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
const failures = [];
const notes = [];
const note = text => { notes.push(text); console.log(text); };
const check = (ok, text) => { note(`${ok ? 'PASS' : 'FAIL'} ${text}`); if (!ok) failures.push(text); };

// --- Test streams -----------------------------------------------------------
const media = path.join(work, 'media');
fs.mkdirSync(media);
const source = ['-f', 'lavfi', '-i', 'testsrc2=size=640x360:rate=25:duration=60', '-f', 'lavfi', '-i', 'sine=frequency=440:duration=60'];
const encode = args => execFileSync(ffmpeg, ['-y', '-loglevel', 'error', ...source, ...args], { stdio: 'inherit' });
const h264 = ['-c:v', 'libx264', '-preset', 'ultrafast', '-g', '50', '-pix_fmt', 'yuv420p', '-c:a', 'aac'];
const mpeg2 = ['-c:v', 'mpeg2video', '-b:v', '1500k', '-g', '25', '-c:a', 'mp2'];
const hls = name => ['-f', 'hls', '-hls_time', '4', '-hls_list_size', '0', '-hls_segment_filename', path.join(media, `${name}%03d.ts`), path.join(media, `${name}.m3u8`)];
encode([...h264, ...hls('h264')]);
encode([...mpeg2, ...hls('mpeg2')]);
encode([...h264, '-f', 'mpegts', path.join(media, 'raw.ts')]);

const server = http.createServer((request, response) => {
  const url = new URL(request.url, 'http://x');
  const [, mode, file] = url.pathname.split('/');
  if (mode === 'stall') { // Accepts the connection, sends headers, then never sends data.
    response.writeHead(200, { 'Content-Type': 'video/mp2t', 'Access-Control-Allow-Origin': '*' });
    response.flushHeaders();
    return;
  }
  if (mode === 'silent') return; // Accepts the request and never answers it.
  if (mode === 'segstall' && !String(file).endsWith('.m3u8')) { // The playlist works; no segment ever arrives.
    response.writeHead(200, { 'Content-Type': 'video/mp2t', 'Access-Control-Allow-Origin': '*' });
    response.write(fs.readFileSync(path.join(media, path.basename(file || ''))).subarray(0, 188 * 20));
    return;
  }
  const target = path.join(media, path.basename(file || ''));
  if (!fs.existsSync(target)) { response.writeHead(404).end(); return; }
  const headers = { 'Content-Type': target.endsWith('.m3u8') ? 'application/vnd.apple.mpegurl' : 'video/mp2t' };
  if (mode === 'cors' || mode === 'segstall') headers['Access-Control-Allow-Origin'] = '*';
  response.writeHead(200, headers);
  if (path.basename(target) !== 'raw.ts') { fs.createReadStream(target).pipe(response); return; }
  // Live-like pacing for the raw transport stream.
  const data = fs.readFileSync(target);
  const step = Math.ceil(data.length / 600);
  let offset = 0;
  const timer = setInterval(() => {
    if (offset >= data.length) { clearInterval(timer); response.end(); return; }
    response.write(data.subarray(offset, offset + step)); offset += step;
  }, 80);
  response.on('close', () => clearInterval(timer));
});
await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
const base = `http://127.0.0.1:${server.address().port}`;
const channels = {
  HlsCors: `${base}/cors/h264.m3u8`,
  HlsNoCors: `${base}/plain/h264.m3u8`,
  Mpeg2Hls: `${base}/cors/mpeg2.m3u8`,
  RawTs: `${base}/plain/raw.ts`,
  Stalled: `${base}/stall/live.ts`,
  SilentHls: `${base}/silent/live.m3u8`,
  HalfHls: `${base}/segstall/h264.m3u8`,
  UdpTs: 'udp://@127.0.0.1:23456', // Only libVLC can open this kind of link.
  DeadHost: 'http://10.255.255.1/live.m3u8', // Unroutable: the connection itself never completes.
};
const playlist = '#EXTM3U\n' + Object.entries(channels).map(([name, url]) => `#EXTINF:-1 tvg-id="${name}" group-title="E2E",${name}\n${url}`).join('\n') + '\n';

// --- Real mouse input and window queries through one PowerShell process ------
const shell = spawn('powershell.exe', ['-NoProfile', '-Command', '-'], { stdio: ['pipe', 'pipe', 'inherit'] });
let shellOutput = '';
shell.stdout.on('data', chunk => { shellOutput += chunk; });
let shellId = 0;
async function ps(script) {
  const mark = `__done${++shellId}__`;
  shell.stdin.write(`${script}\nWrite-Output '${mark}'\n`);
  for (let i = 0; i < 400; i++) {
    const at = shellOutput.indexOf(mark);
    if (at !== -1) { const text = shellOutput.slice(0, at).trim(); shellOutput = shellOutput.slice(at + mark.length); return text; }
    await sleep(50);
  }
  throw new Error(`PowerShell timeout: ${script.slice(0, 80)}`);
}
const native = `
using System; using System.Text; using System.Drawing; using System.Runtime.InteropServices;
public static class E2E {
  [StructLayout(LayoutKind.Sequential)] public struct P { public int X; public int Y; }
  [DllImport("user32.dll")] static extern bool SetProcessDPIAware();
  [DllImport("user32.dll")] static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] static extern void mouse_event(uint f, uint x, uint y, uint d, UIntPtr e);
  [DllImport("user32.dll")] static extern bool ClientToScreen(IntPtr h, ref P p);
  [DllImport("user32.dll")] static extern IntPtr WindowFromPoint(P p);
  [DllImport("user32.dll")] static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("user32.dll", CharSet=CharSet.Unicode)] static extern int GetClassName(IntPtr h, StringBuilder s, int n);
  [DllImport("user32.dll")] static extern IntPtr SendMessageTimeout(IntPtr h, uint m, IntPtr w, IntPtr l, uint f, uint t, out IntPtr r);
  public static void Init() { SetProcessDPIAware(); }
  public static string Origin(IntPtr h) { SetForegroundWindow(h); P p = new P(); ClientToScreen(h, ref p); return p.X + "," + p.Y; }
  public static string Click(int x, int y) {
    P p = new P(); p.X = x; p.Y = y; StringBuilder s = new StringBuilder(200); GetClassName(WindowFromPoint(p), s, 200);
    SetCursorPos(x, y); System.Threading.Thread.Sleep(40);
    mouse_event(2, 0, 0, 0, UIntPtr.Zero); System.Threading.Thread.Sleep(30); mouse_event(4, 0, 0, 0, UIntPtr.Zero);
    return s.ToString();
  }
  public static string At(int x, int y) { P p = new P(); p.X = x; p.Y = y; StringBuilder s = new StringBuilder(200); GetClassName(WindowFromPoint(p), s, 200); return s.ToString(); }
  [DllImport("user32.dll")] static extern bool MoveWindow(IntPtr h, int x, int y, int w, int t, bool r);
  [DllImport("user32.dll")] static extern int GetSystemMetrics(int i);
  public static string Fill(IntPtr h) { int w = Math.Min(1500, GetSystemMetrics(0)), t = Math.Min(940, GetSystemMetrics(1) - 40); MoveWindow(h, 0, 0, w, t, true); return GetSystemMetrics(0) + "x" + GetSystemMetrics(1); }
  public static bool Alive(IntPtr h, uint ms) { IntPtr r; return SendMessageTimeout(h, 0, IntPtr.Zero, IntPtr.Zero, 2, ms, out r) != IntPtr.Zero; }
  // Share of clearly coloured pixels: the test pattern is colourful, an empty player is black.
  public static string Colour(int x, int y, int w, int h) {
    using (Bitmap b = new Bitmap(w, h)) { using (Graphics g = Graphics.FromImage(b)) g.CopyFromScreen(x, y, 0, 0, b.Size);
      int hit = 0, all = 0; for (int i = 0; i < w; i += 7) for (int j = 0; j < h; j += 7) { Color c = b.GetPixel(i, j); all++;
        int hi = Math.Max(c.R, Math.Max(c.G, c.B)), lo = Math.Min(c.R, Math.Min(c.G, c.B)); if (hi > 120 && hi - lo > 80) hit++; }
      return (100 * hit / Math.Max(1, all)).ToString(); }
  }
}`;
await ps(`Add-Type -ReferencedAssemblies System.Drawing -TypeDefinition ([Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('${Buffer.from(native).toString('base64')}'))); [E2E]::Init()`);

// --- App and DevTools protocol ----------------------------------------------
const port = 9333;
const app = spawn(exe, [`--remote-debugging-port=${port}`, `--user-data-dir=${path.join(work, 'profile')}`], { stdio: 'ignore' });
let exited = null;
app.on('exit', code => { exited = code === null ? 'signal' : code; });
let socket;
let messageId = 0;
const pending = new Map();
for (let i = 0; i < 120 && !socket; i++) {
  await sleep(500);
  try {
    const page = (await (await fetch(`http://127.0.0.1:${port}/json`)).json()).find(item => item.type === 'page' && item.url.includes('index.html'));
    if (page) { socket = new WebSocket(page.webSocketDebuggerUrl); await new Promise((ok, bad) => { socket.onopen = ok; socket.onerror = bad; }); }
  } catch { socket = null; }
}
if (!socket) throw new Error('The app did not start.');
socket.onmessage = event => {
  const message = JSON.parse(event.data);
  if (message.id && pending.has(message.id)) { pending.get(message.id)(message); pending.delete(message.id); }
};
function send(method, params, timeout = 15000) {
  return new Promise((resolve, reject) => {
    const id = ++messageId;
    const timer = setTimeout(() => { pending.delete(id); reject(new Error(`no answer to ${method} in ${timeout} ms`)); }, timeout);
    pending.set(id, message => {
      clearTimeout(timer);
      if (message.error) {
        reject(new Error(`${method}: ${message.error.message || 'DevTools error'}`));
        return;
      }
      resolve(message.result);
    });
    socket.send(JSON.stringify({ id, method, params }));
  });
}
async function run(expression, timeout) {
  const result = await send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true }, timeout);
  if (!result) throw new Error('DevTools returned no result');
  if (result.exceptionDetails) throw new Error(result.exceptionDetails.exception?.description || result.exceptionDetails.text);
  if (!result.result) throw new Error('DevTools returned no evaluation result');
  return result.result.value;
}

// The main process owns the window, so a blocked one means a frozen application.
let worstPing = 0;
let slowest = 0;
let pinging = true;
// The deliberate reload below destroys the old execution context. Do not
// mistake that expected navigation for a frozen application.
let pingerEnabled = false;
let frozenAt = '';
let step = 'start';
const pinger = (async () => {
  while (pinging) {
    if (!pingerEnabled) { await sleep(150); continue; }
    const pageStarted = Date.now();
    try { await run('1', 12000); } catch (error) { if (pinging && !frozenAt) frozenAt = `${step}: ${error.message}`; }
    if (Date.now() - pageStarted > 1000) note(`slow page: ${Date.now() - pageStarted} ms during "${step}"`);
    const started = Date.now();
    try { await run('window.desktopAPI.getAlwaysOnTop().then(() => 1)', 12000); } catch (error) { if (pinging && !frozenAt) frozenAt = `${step}: ${error.message}`; }
    const took = Date.now() - started;
    if (took > 1000) note(`slow main process: ${took} ms during "${step}"`);
    worstPing = Math.max(worstPing, took);
    await sleep(150);
  }
})();

try {
  await sleep(4000);
  const saved = JSON.stringify({ lang: 'fa', onboardingComplete: true, activePackId: 'local_e2e', customSources: [{ id: 'local_e2e', name: 'E2E', url: '', content: playlist, _local: true }], settings: { playbackEngine: 'auto' } });
  await run(`localStorage.setItem('4kings_desktop_v1', ${JSON.stringify(saved)}); location.reload(); 1`);
  await sleep(6000);
  check((await run(`document.querySelectorAll('.channel-item').length`)) === Object.keys(channels).length, 'local test playlist is listed');
  note(`libVLC status: ${await run('window.desktopAPI.getLibVlcStatus().then(JSON.stringify)')}`);
  pingerEnabled = true;

  const handle = await ps(`(Get-Process | Where-Object { $_.MainWindowTitle -like '4Kings TV*' } | Select-Object -First 1).MainWindowHandle.ToInt64()`);
  note(`screen ${await ps(`[E2E]::Fill([IntPtr]${handle})`)}`);
  await sleep(1500);
  step = 'idle';
  const [originX, originY] = (await ps(`[E2E]::Origin([IntPtr]${handle})`)).split(',').map(Number);
  const ratio = await run('devicePixelRatio');
  note(`viewport ${await run('innerWidth + "x" + innerHeight')} at ${originX},${originY}, scale ${ratio}`);
  // The page scrolls smoothly, so measure only once the element has stopped moving.
  const boxOf = selector => run(`(async () => { const e = document.querySelector(${JSON.stringify(selector)}); if (!e) return null;
    e.scrollIntoView({ block: 'nearest', behavior: 'instant' });
    let r = e.getBoundingClientRect();
    for (let still = 0, i = 0; still < 3 && i < 40; i++) { await new Promise(done => setTimeout(done, 50)); const n = e.getBoundingClientRect(); still = n.top === r.top && n.left === r.left ? still + 1 : 0; r = n; }
    const top = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
    return { x: r.left, y: r.top, w: r.width, h: r.height, reachable: !!top && (e === top || e.contains(top)), top: top ? top.tagName + '#' + top.id + '.' + top.className : 'nothing' }; })()`);
  async function click(selector) {
    const box = await boxOf(selector);
    if (!box || !box.w) throw new Error(`not visible: ${selector}`);
    const hit = await ps(`[E2E]::Click(${Math.round(originX + (box.x + box.w / 2) * ratio)}, ${Math.round(originY + (box.y + box.h / 2) * ratio)})`);
    await sleep(350);
    return box.reachable ? hit : `${hit}, page element ${box.top}`;
  }
  async function colour() {
    const box = await boxOf('#playerVideoWrap');
    return Number(await ps(`[E2E]::Colour(${Math.round(originX + box.x * ratio)}, ${Math.round(originY + box.y * ratio)}, ${Math.round(box.w * ratio)}, ${Math.round(box.h * ratio)})`));
  }
  const underPlayer = async () => {
    const box = await boxOf('#playerVideoWrap');
    const owner = await ps(`[E2E]::At(${Math.round(originX + (box.x + box.w / 2) * ratio)}, ${Math.round(originY + (box.y + box.h / 2) * ratio)})`);
    const video = await run(`(() => { const v = document.getElementById('video'); return 'ready ' + v.readyState + ', ' + v.videoWidth + 'x' + v.videoHeight + ', t=' + v.currentTime.toFixed(1) + (v.error ? ', error ' + v.error.code : ''); })()`);
    return `box ${Math.round(box.x)},${Math.round(box.y)} ${Math.round(box.w)}x${Math.round(box.h)}, window on top ${owner}, <video> ${video}`;
  };
  const engine = () => run(`document.getElementById('infoEngine').textContent`);
  async function play(name) {
    step = `play ${name}`;
    await run(`(() => { const row = [...document.querySelectorAll('.channel-item')].find(e => e.textContent.includes(${JSON.stringify(name)})); row.setAttribute('data-e2e', ${JSON.stringify(name)}); })()`);
    return click(`[data-e2e="${name}"]`);
  }
  async function settingsRespond(when) {
    step = `settings ${when}`;
    await click('#navSettings');
    const dead = [];
    for (const panel of ['playback', 'sync', 'sources', 'parental', 'update', 'diagnostics', 'about', 'appearance']) {
      const hit = await click(`.settings-nav-item[data-settings-panel=${panel}]`);
      const open = await run(`getComputedStyle(document.querySelector('.settings-panel[data-settings-panel=${panel}]')).display !== 'none'`);
      if (!open) dead.push(`${panel} (click went to ${hit})`);
    }
    check(!dead.length, `all 8 settings tiles react to the mouse ${when}${dead.length ? `: dead ${dead.join(', ')}` : ''}`);
    await run(`(() => { const s = document.getElementById('settingTheme'); s.selectedIndex = (s.selectedIndex + 1) % s.options.length; window.__applied = 0; document.getElementById('btnApplySettings').addEventListener('click', () => { window.__applied++; }, { once: true }); })()`);
    const hit = await click('#btnApplySettings');
    check((await run('window.__applied')) === 1, `Apply settings reacts to the mouse ${when} (click went to ${hit})`);
    await click('#nav .nav-item, .nav-item');
    await sleep(500);
  }

  await settingsRespond('before playback');
  for (const [name, wait] of [['HlsCors', 7000], ['HlsNoCors', 7000], ['Mpeg2Hls', 14000], ['RawTs', 14000]]) {
    await play(name);
    await sleep(wait);
    const share = await colour();
    check(share > 15, `${name} shows a picture (coloured ${share}%, engine "${await engine()}"; ${await underPlayer()})`);
  }
  step = 'libVLC past its start-up timeout';
  await sleep(10000);
  check(await colour() > 15, `libVLC keeps playing after its start-up timeout (engine "${await engine()}"; ${await underPlayer()})`);
  await settingsRespond('during playback');
  check(await colour() > 15, `libVLC picture returns after Settings (${await underPlayer()})`);
  step = 'libVLC fullscreen';
  const key = async () => { for (const type of ['rawKeyDown', 'keyUp']) await send('Input.dispatchKeyEvent', { type, key: 'f', code: 'KeyF', windowsVirtualKeyCode: 70 }); await sleep(2500); };
  await run('document.activeElement && document.activeElement.blur()');
  await key();
  check(await colour() > 15 && await run(`document.getElementById('playerVideoWrap').getBoundingClientRect().width > innerWidth * 0.95`), `libVLC fills the window in fullscreen (${await underPlayer()})`);
  check(await run('innerWidth >= screen.width - 2 && innerHeight >= screen.height - 2'), `the window covers the whole screen (${await run("innerWidth + 'x' + innerHeight + ' of ' + screen.width + 'x' + screen.height")})`);
  await key();
  check(await colour() > 15 && await run(`document.getElementById('playerVideoWrap').getBoundingClientRect().width < innerWidth * 0.95`), `libVLC returns from fullscreen (${await underPlayer()})`);
  check(await run('innerHeight < screen.height - 20'), 'the window leaves the full screen again');
  const udp = spawn(ffmpeg, ['-loglevel', 'error', '-re', '-stream_loop', '-1', '-i', path.join(media, 'raw.ts'), '-c', 'copy', '-f', 'mpegts', 'udp://127.0.0.1:23456?pkt_size=1316'], { stdio: 'ignore' });
  await play('UdpTs');
  await sleep(14000);
  check(await colour() > 15, `a UDP stream plays in libVLC (engine "${await engine()}"; ${await underPlayer()})`);
  udp.kill();
  await play('Stalled');
  await sleep(20000);
  note(`stalled stream: engine "${await engine()}"`);
  await settingsRespond('with a stalled stream');
  // Channels that no engine can play: HLS.js, then libVLC, then the browser engine. Follow the whole
  // chain and watch the main process, which owns the window, at every switch.
  for (const name of ['SilentHls', 'HalfHls', 'DeadHost']) {
    await play(name);
    step = `engine chain ${name}`;
    const seen = [];
    const started = Date.now();
    worstPing = 0;
    while (Date.now() - started < 50000) {
      const now = await engine();
      if (seen.at(-1)?.now !== now) seen.push({ now, at: Math.round((Date.now() - started) / 1000) });
      await sleep(400);
    }
    note(`${name}: ${seen.map(item => `${item.at}s ${item.now}`).join(' -> ')}`);
    check(worstPing < 1500, `${name}: the window keeps responding while engines switch (slowest answer ${worstPing} ms)`);
    slowest = Math.max(slowest, worstPing);
    check(/ناموفق/.test(seen.at(-1).now), `${name}: gives up with an error instead of staying black (last engine "${seen.at(-1).now}")`);
  }
  // The reported freeze: leave a channel while libVLC is stuck waiting for its first segment.
  await play('HalfHls');
  await sleep(14000);
  note(`leaving HalfHls while the engine is "${await engine()}"`);
  worstPing = 0;
  await play('HlsCors');
  await sleep(7000);
  check(await colour() > 15 && worstPing < 1500, `the next channel plays after leaving a stuck libVLC stream (slowest answer ${worstPing} ms; ${await underPlayer()})`);
  slowest = Math.max(slowest, worstPing);
  step = 'fast zapping';
  for (let round = 0; round < 8; round++) for (const name of ['Mpeg2Hls', 'RawTs', 'Stalled', 'HlsCors']) { await play(name); await sleep(round % 2 ? 1500 : 150); }
  step = 'after zapping';
  await play('HlsCors');
  await sleep(7000);
  const share = await colour();
  check(share > 15, `picture returns after fast zapping (coloured ${share}%, engine "${await engine()}")`);
  check((await ps(`[E2E]::Alive([IntPtr]${handle}, 5000)`)) === 'True', 'window answers Windows messages');
} catch (error) {
  check(false, `${step}: ${error.message}`);
}
pinging = false;
await Promise.race([pinger, sleep(13000)]);
check(!frozenAt, `the app never froze${frozenAt ? `, but it did at ${frozenAt}` : ''}`);
slowest = Math.max(slowest, worstPing);
check(slowest < 2500, `slowest main-process answer ${slowest} ms`);
check(exited === null, `the app did not crash${exited === null ? '' : ` (exit ${exited})`}`);

const annotation = text => text.replace(/%/g, '%25').replace(/\r/g, '%0D').replace(/\n/g, '%0A');
console.log(`::notice title=Windows app check::${annotation(notes.join('\n'))}`);
if (failures.length) console.log(`::error title=Windows app check failed::${annotation(failures.join('\n'))}`);
app.kill();
shell.kill();
server.closeAllConnections();
server.close();
setTimeout(() => process.exit(failures.length ? 1 : 0), 500);
