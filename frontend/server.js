import http from "node:http";
import https from "node:https";
import { createReadStream } from "node:fs";
import { fileURLToPath } from "node:url";
import path from "node:path";

const root = path.dirname(fileURLToPath(import.meta.url));
const port = Number(process.env.PORT || 5173);
const host = process.env.HOST || "127.0.0.1";
const backend = new URL(
  process.env.MOBER_BACKEND_URL || "http://localhost:8080",
);
if (
  !["http:", "https:"].includes(backend.protocol) ||
  backend.username ||
  backend.password ||
  backend.pathname !== "/" ||
  backend.search ||
  backend.hash
) {
  throw new Error(
    "MOBER_BACKEND_URL deve ser uma origem HTTP(S), sem credenciais ou caminho",
  );
}

const transport = backend.protocol === "https:" ? https : http;
const allowed = new Map([
  ["/", "index.html"],
  ["/index.html", "index.html"],
  ["/styles.css", "styles.css"],
  ["/app.js", "app.js"],
  ["/data.js", "data.js"],
  ["/location.js", "location.js"],
]);

const types = {
  ".html": "text/html; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".js": "text/javascript; charset=utf-8",
};

const server = http.createServer((req, res) => {
  const url = new URL(req.url, "http://localhost");
  if (
    url.pathname === "/api/auth/login" ||
    url.pathname === "/api/hubs/availability"
  ) {
    const proxy = transport.request(
      new URL(req.url, backend),
      { method: req.method, headers: { ...req.headers, host: backend.host } },
      (upstream) => {
        res.writeHead(upstream.statusCode, upstream.headers);
        upstream.pipe(res);
      },
    );
    proxy.on("error", () => {
      if (!res.headersSent)
        res.writeHead(502, { "Content-Type": "text/plain" });
      res.end("Backend indisponível");
    });
    req.pipe(proxy);
    return;
  }
  const file = allowed.get(url.pathname);
  if (!file) {
    res.writeHead(404);
    res.end("Não encontrado");
    return;
  }
  res.writeHead(200, { "Content-Type": types[path.extname(file)] });
  createReadStream(path.join(root, file)).pipe(res);
});
server.listen(port, host, () =>
  console.log(`Möber: http://${host}:${server.address().port}`),
);
