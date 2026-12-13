#!/usr/bin/env node
/*
 * One local address for the whole system, so a single forwarded port (VS Code's Ports panel, or any tunnel)
 * serves everything the way production does behind nginx (infra/3in1/nginx-site.conf.template):
 *   /realms/... and /resources/... Keycloak's sign-in pages and their files (8180)
 *   /admin...                     refused: Keycloak's admin console never goes through a tunnel
 *   /hr... and HR's root files    HR & Payroll (8000): see HR_PATHS
 *   everything else               the web app (3000): / (welcome), /finance, /operations, /sales, /portal, /executive, /api
 * Started by `scripts/dev-stack.py --public-url ...`. On its own:
 *   node scripts/dev-gateway.mjs        (GATEWAY_PORT, FINANCE_PORT, KEYCLOAK_PORT, HR_PORT change the ports)
 * Nothing about a request (bodies, cookies, tokens) is logged.
 */
import http from "node:http";
import net from "node:net";

const PORT = Number(process.env.GATEWAY_PORT ?? 8088);
const FINANCE = Number(process.env.FINANCE_PORT ?? 3000);
const KEYCLOAK = Number(process.env.KEYCLOAK_PORT ?? 8180);
const HR = Number(process.env.HR_PORT ?? 8000);

/** Headers that describe one hop only; never passed on (an upgrade request keeps its own, see below). */
const HOP = new Set(["connection", "keep-alive", "proxy-authenticate", "proxy-authorization", "te", "trailer", "transfer-encoding", "upgrade"]);

/** HR's pages, and what it serves from the site root: the same list as infra/3in1/nginx-site.conf.template. */
const HR_PATHS = /^\/(?:(?:hr|build|js|images|models|storage|translations|cookie-consent|email-templates|page)(?:\/|$)|(?:initial-locale|logo\.svg|up)$)/;

function upstreamFor(url) {
  const path = (url ?? "/").split("?")[0];
  if (path === "/admin" || path.startsWith("/admin/")) return null;
  if (path.startsWith("/realms/") || path.startsWith("/resources/")) return KEYCLOAK;
  if (HR_PATHS.test(path)) return HR;
  return FINANCE;
}

/** The request's headers for the app behind, saying where it really came from; a tunnel's own values win. */
function forwardedHeaders(req, keepHop = false) {
  const headers = {};
  for (const [name, value] of Object.entries(req.headers)) if (keepHop || !HOP.has(name)) headers[name] = value;
  const proto = req.headers["x-forwarded-proto"] ?? "http";
  headers["x-forwarded-host"] = req.headers["x-forwarded-host"] ?? req.headers.host ?? `localhost:${PORT}`;
  headers["x-forwarded-proto"] = proto;
  headers["x-forwarded-port"] = req.headers["x-forwarded-port"] ?? (proto === "https" ? "443" : String(PORT));
  headers["x-forwarded-for"] = [req.headers["x-forwarded-for"], req.socket.remoteAddress].filter(Boolean).join(", ");
  // VS Code's tunnel rewrites Origin to the local address; the apps' cross-site checks need the one the browser used.
  const origin = req.headers.origin;
  if (origin && req.headers["x-forwarded-host"] && /^https?:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/.test(origin)) {
    headers.origin = `${proto}://${req.headers["x-forwarded-host"]}`;
  }
  return headers;
}

function refuse(res, status, text) {
  if (!res.headersSent) res.writeHead(status, { "content-type": "text/plain; charset=utf-8", "cache-control": "no-store" });
  res.end(`${text}\n`);
}

const server = http.createServer((req, res) => {
  const port = upstreamFor(req.url);
  if (port === null) return refuse(res, 403, "Not available through this address.");
  const upstream = http.request({ host: "127.0.0.1", port, method: req.method, path: req.url, headers: forwardedHeaders(req) }, (answer) => {
    const headers = {};
    for (const [name, value] of Object.entries(answer.headers)) if (!HOP.has(name)) headers[name] = value;
    res.writeHead(answer.statusCode ?? 502, answer.statusMessage, headers);
    answer.pipe(res); // streamed as it comes (the live feed is Server-Sent Events)
  });
  upstream.on("error", () => refuse(res, 502, "That part of the system is not running. Start it with scripts/dev-stack.py."));
  res.on("close", () => { if (!res.writableFinished) upstream.destroy(); });
  req.pipe(upstream);
});

// WebSockets and other upgrades are piped through untouched.
server.on("upgrade", (req, socket, head) => {
  const port = upstreamFor(req.url);
  if (port === null) return socket.destroy();
  const upstream = net.connect(port, "127.0.0.1", () => {
    const lines = [`${req.method} ${req.url} HTTP/1.1`];
    for (const [name, value] of Object.entries(forwardedHeaders(req, true))) for (const v of [value].flat()) lines.push(`${name}: ${v}`);
    upstream.write(`${lines.join("\r\n")}\r\n\r\n`);
    if (head?.length) upstream.write(head);
    socket.pipe(upstream).pipe(socket);
  });
  upstream.on("error", () => socket.destroy());
  socket.on("error", () => upstream.destroy());
});

server.listen(PORT, "127.0.0.1", () => {
  console.log(`Gateway on http://127.0.0.1:${PORT}: /finance -> ${FINANCE}, /realms and /resources -> ${KEYCLOAK}, the rest -> ${HR}`);
});
