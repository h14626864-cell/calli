// Relays the app's audio WebSocket to Modulate so the real API key never ships inside the APK.
//   MODULATE_API_KEY=... PROXY_TOKEN=... node modulate-proxy.js     (put it behind HTTPS/wss)
// App side (.env): MODULATE_PROXY_URL=wss://your-host   MODULATE_PROXY_TOKEN=<same PROXY_TOKEN>
const http = require('http');
const { WebSocketServer, WebSocket } = require('ws');

const KEY = process.env.MODULATE_API_KEY;
const TOKEN = process.env.PROXY_TOKEN;
const PORT = Number(process.env.PORT || 8080);
const MAX_SESSIONS = Number(process.env.MAX_SESSIONS || 20);
const MAX_SESSION_MS = Number(process.env.MAX_SESSION_MS || 60 * 60 * 1000);
const UPSTREAM = 'wss://platform.modulate.ai/api/velma-2-synthetic-voice-detection-streaming';
if (!KEY || !TOKEN) { console.error('Set MODULATE_API_KEY and PROXY_TOKEN'); process.exit(1); }

let active = 0;
const server = http.createServer((_, res) => { res.writeHead(200); res.end('ok'); });
const wss = new WebSocketServer({ server });

wss.on('connection', (client, req) => {
  const q = new URL(req.url, 'http://x').searchParams;
  if (q.get('token') !== TOKEN) return client.close(4001, 'bad token');
  if (active >= MAX_SESSIONS) return client.close(4030, 'busy');
  active++;

  // Only forward the audio parameters; the key is added here.
  const up = new URLSearchParams({
    api_key: KEY,
    audio_format: 's16le',
    sample_rate: '16000',
    num_channels: '1',
  });
  const upstream = new WebSocket(`${UPSTREAM}?${up}`);
  const pending = [];
  const timer = setTimeout(() => client.close(1000, 'max duration'), MAX_SESSION_MS);

  client.on('message', (data, isBinary) => {
    if (upstream.readyState === WebSocket.OPEN) upstream.send(data, { binary: isBinary });
    else pending.push([data, isBinary]);
  });
  upstream.on('open', () => { for (const [d, b] of pending) upstream.send(d, { binary: b }); pending.length = 0; });
  upstream.on('message', (data, isBinary) => {
    if (client.readyState === WebSocket.OPEN) client.send(data, { binary: isBinary });
  });

  const end = (code, reason) => {
    clearTimeout(timer);
    active = Math.max(0, active - 1);
    // 1005/1006 cannot be sent in a close frame
    const c = code >= 1000 && code < 5000 && ![1005, 1006, 1015].includes(code) ? code : 1011;
    if (client.readyState <= WebSocket.OPEN) client.close(c, String(reason || '').slice(0, 100));
    if (upstream.readyState <= WebSocket.OPEN) upstream.close();
  };
  upstream.on('close', end);
  upstream.on('error', () => end(1011, 'upstream error'));
  client.on('close', () => end(1000, 'client closed'));
  client.on('error', () => end(1011, 'client error'));
});

server.listen(PORT, () => console.log(`proxy listening on :${PORT}`));
