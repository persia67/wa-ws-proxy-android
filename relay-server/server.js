#!/usr/bin/env node
// WA WS Proxy — self-hosted relay (alternative to the Cloudflare Worker)
// Same protocol as worker/worker.js, for a VPS:
//   PORT=8080 TOKEN=secret node server.js
// Put it behind a TLS reverse proxy (Caddy/nginx) or behind Cloudflare
// (orange-cloud DNS record) so the app can use https://your-domain.
// Optional: TLS_CERT=/path/fullchain.pem TLS_KEY=/path/privkey.pem to serve TLS directly.

'use strict';
const fs = require('fs');
const http = require('http');
const https = require('https');
const net = require('net');
const { WebSocketServer } = require('ws');

const env = process.env;
const PORT = parseInt(env.PORT || '8080', 10);
const TOKEN = env.TOKEN || '';
const SEND_PROXY = env.SEND_PROXY !== '0';
const TARGETS = {
  chat: { host: env.CHAT_HOST || 'g.whatsapp.net', port: parseInt(env.CHAT_PORT || '5222', 10) },
  media: { host: env.MEDIA_HOST || 'whatsapp.net', port: parseInt(env.MEDIA_PORT || '443', 10) },
};
const MAX_BUFFER = 4 * 1024 * 1024;

function clientIp(req) {
  const h = req.headers['cf-connecting-ip'] || (req.headers['x-forwarded-for'] || '').split(',')[0];
  let ip = (h || req.socket.remoteAddress || '').trim();
  if (ip.startsWith('::ffff:')) ip = ip.slice(7);
  return ip;
}

function proxyHeader(ip, dstPort) {
  const sport = 1024 + Math.floor(Math.random() * 64000);
  if (net.isIPv4(ip)) return `PROXY TCP4 ${ip} 127.0.0.1 ${sport} ${dstPort}\r\n`;
  if (net.isIPv6(ip)) return `PROXY TCP6 ${ip} ::1 ${sport} ${dstPort}\r\n`;
  return 'PROXY UNKNOWN\r\n';
}

function probe(t) {
  return new Promise((resolve, reject) => {
    const started = Date.now();
    const s = net.connect(t.port, t.host);
    s.setTimeout(8000, () => { s.destroy(); reject(new Error('timeout')); });
    s.once('connect', () => { s.destroy(); resolve(Date.now() - started); });
    s.once('error', reject);
  });
}

async function onRequest(req, res) {
  const url = new URL(req.url, 'http://x');
  const authed = !TOKEN || url.searchParams.get('k') === TOKEN;
  if (url.pathname.endsWith('/health') && authed) {
    const out = { ok: true, service: 'wa-ws-relay', version: 1 };
    if (url.searchParams.get('probe') === '1') {
      for (const kind of ['chat', 'media']) {
        try { out[`${kind}_ms`] = await probe(TARGETS[kind]); } catch (e) { out.ok = false; out[`${kind}_error`] = e.message; }
      }
    }
    res.writeHead(200, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' });
    return res.end(JSON.stringify(out));
  }
  res.writeHead(404); res.end('Not found');
}

function relay(ws, target, header, label) {
  const tcp = net.connect(target.port, target.host);
  tcp.setNoDelay(true);
  let closed = false;
  const closeAll = () => {
    if (closed) return;
    closed = true;
    try { ws.close(); } catch (_) {}
    tcp.destroy();
  };
  if (header) tcp.write(header);

  ws.on('message', (data) => {
    if (!tcp.write(data)) ws._socket.pause();
  });
  tcp.on('drain', () => ws._socket.resume());
  tcp.on('data', (chunk) => {
    ws.send(chunk);
    if (ws.bufferedAmount > MAX_BUFFER) {
      tcp.pause();
      const timer = setInterval(() => {
        if (closed || ws.bufferedAmount < MAX_BUFFER / 2) { clearInterval(timer); tcp.resume(); }
      }, 20);
    }
  });
  tcp.on('error', (e) => { console.log(`[${label}] upstream error: ${e.message}`); closeAll(); });
  tcp.on('close', closeAll);
  ws.on('close', closeAll);
  ws.on('error', closeAll);
}

const server = env.TLS_CERT && env.TLS_KEY
  ? https.createServer({ cert: fs.readFileSync(env.TLS_CERT), key: fs.readFileSync(env.TLS_KEY) }, onRequest)
  : http.createServer(onRequest);
const wss = new WebSocketServer({ noServer: true, perMessageDeflate: false, maxPayload: 16 * 1024 * 1024 });

server.on('upgrade', (req, socket, head) => {
  const url = new URL(req.url, 'http://x');
  const authed = !TOKEN || url.searchParams.get('k') === TOKEN;
  const kind = url.searchParams.get('t');
  const target = TARGETS[kind];
  if (!authed || !target) {
    socket.end('HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\n');
    return;
  }
  const sendHeader = kind === 'chat' && SEND_PROXY && url.searchParams.get('pp') !== '0';
  const ip = clientIp(req);
  wss.handleUpgrade(req, socket, head, (ws) => {
    relay(ws, target, sendHeader ? proxyHeader(ip, target.port) : null, `${kind} ${ip}`);
  });
});

server.listen(PORT, () => console.log(`wa-ws-relay listening on :${PORT}${TOKEN ? ' (token required)' : ''}`));
