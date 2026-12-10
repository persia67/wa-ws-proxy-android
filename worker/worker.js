// WA WS Proxy — Cloudflare Worker relay
// ------------------------------------------------------------
// The Android app tunnels each WhatsApp TCP connection over a WebSocket
// to this Worker. The Worker opens a raw TCP socket to WhatsApp's edge and
// relays bytes both ways — the same thing the official WhatsApp proxy
// (github.com/WhatsApp/proxy, HAProxy) does:
//
//   chat  (t=chat)  -> g.whatsapp.net:5222   (with PROXY v1 header, like HAProxy "send-proxy")
//   media (t=media) -> whatsapp.net:443      (raw TLS passthrough)
//
// Only these two fixed targets are reachable, so the Worker can't be abused
// as an open proxy. Set a TOKEN variable so only your app can use it.
//
// Environment variables (Settings -> Variables in the dashboard):
//   TOKEN       secret shared with the app (recommended)
//   SEND_PROXY  "0" to never send the PROXY header (default: send)
//   CHAT_HOST / CHAT_PORT / MEDIA_HOST / MEDIA_PORT  optional overrides

import { connect } from 'cloudflare:sockets';

const DEFAULTS = {
  CHAT_HOST: 'g.whatsapp.net',
  CHAT_PORT: '5222',
  MEDIA_HOST: 'whatsapp.net',
  MEDIA_PORT: '443',
};

const enc = new TextEncoder();

function cfg(env, key) {
  return (env && env[key]) || DEFAULTS[key];
}

function targetFor(env, kind) {
  if (kind === 'chat') return { hostname: cfg(env, 'CHAT_HOST'), port: parseInt(cfg(env, 'CHAT_PORT'), 10) };
  if (kind === 'media') return { hostname: cfg(env, 'MEDIA_HOST'), port: parseInt(cfg(env, 'MEDIA_PORT'), 10) };
  return null;
}

function proxyHeader(request, dstPort) {
  const ip = (request.headers.get('CF-Connecting-IP') || '').trim();
  const sport = 1024 + Math.floor(Math.random() * 64000);
  if (/^\d{1,3}(\.\d{1,3}){3}$/.test(ip)) return `PROXY TCP4 ${ip} 127.0.0.1 ${sport} ${dstPort}\r\n`;
  if (ip.includes(':')) return `PROXY TCP6 ${ip} ::1 ${sport} ${dstPort}\r\n`;
  return 'PROXY UNKNOWN\r\n';
}

function json(obj, status = 200) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' },
  });
}

function notFound() {
  return new Response('Not found', { status: 404 });
}

async function probe(target) {
  const started = Date.now();
  const sock = connect(target);
  try {
    await Promise.race([
      sock.opened,
      new Promise((_, reject) => setTimeout(() => reject(new Error('timeout')), 8000)),
    ]);
    return Date.now() - started;
  } finally {
    try { sock.close(); } catch (_) { /* ignore */ }
  }
}

function relay(ws, target, header) {
  let closed = false;
  const sock = connect(target);
  const writer = sock.writable.getWriter();

  const closeAll = (code, reason) => {
    if (closed) return;
    closed = true;
    try { ws.close(code, reason); } catch (_) {}
    try { sock.close(); } catch (_) {}
  };

  let chain = header ? writer.write(enc.encode(header)) : Promise.resolve();
  chain = chain.catch(() => closeAll(1011, 'upstream write failed'));

  ws.addEventListener('message', (ev) => {
    if (closed) return;
    const d = ev.data;
    const bytes = typeof d === 'string' ? enc.encode(d) : new Uint8Array(d);
    chain = chain
      .then(() => (closed ? undefined : writer.write(bytes)))
      .catch(() => closeAll(1011, 'upstream write failed'));
  });
  ws.addEventListener('close', () => closeAll(1000, 'client closed'));
  ws.addEventListener('error', () => closeAll(1011, 'client error'));

  sock.readable
    .pipeTo(new WritableStream({
      write(chunk) {
        if (closed) return;
        try { ws.send(chunk); } catch (_) { closeAll(1011, 'send failed'); }
      },
      close() { closeAll(1000, 'upstream closed'); },
      abort() { closeAll(1011, 'upstream aborted'); },
    }))
    .catch(() => closeAll(1011, 'upstream error'));
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const token = (env && env.TOKEN) || '';
    const authed = !token || url.searchParams.get('k') === token;

    if (url.pathname.endsWith('/health')) {
      if (!authed) return notFound();
      const out = { ok: true, service: 'wa-ws-relay', version: 1 };
      if (url.searchParams.get('probe') === '1') {
        for (const kind of ['chat', 'media']) {
          try {
            out[`${kind}_ms`] = await probe(targetFor(env, kind));
          } catch (e) {
            out.ok = false;
            out[`${kind}_error`] = String((e && e.message) || e);
          }
        }
      }
      return json(out);
    }

    if ((request.headers.get('Upgrade') || '').toLowerCase() !== 'websocket') return notFound();
    if (!authed) return notFound();

    const kind = url.searchParams.get('t');
    const target = targetFor(env, kind);
    if (!target) return new Response('Bad target', { status: 400 });

    const sendHeader = kind === 'chat'
      && url.searchParams.get('pp') !== '0'
      && (env && env.SEND_PROXY) !== '0';

    const pair = new WebSocketPair();
    const [client, server] = Object.values(pair);
    server.accept();
    relay(server, target, sendHeader ? proxyHeader(request, target.port) : null);
    return new Response(null, { status: 101, webSocket: client });
  },
};
