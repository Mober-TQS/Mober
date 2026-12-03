import test from "node:test";
import assert from "node:assert/strict";
import { createServer } from "node:http";
import { spawn } from "node:child_process";
import { once } from "node:events";
import { fileURLToPath } from "node:url";

test("servidor serve a interface e encaminha apenas as rotas da API", async (t) => {
  const received = [];
  const upstream = createServer((req, res) => {
    let body = "";
    req.on("data", (chunk) => (body += chunk));
    req.on("end", () => {
      received.push({
        url: req.url,
        method: req.method,
        authorization: req.headers.authorization,
        body,
      });
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end('{"ok":true}');
    });
  });
  upstream.listen(0, "127.0.0.1");
  await once(upstream, "listening");
  t.after(() => upstream.close());
  const child = spawn(
    process.execPath,
    [fileURLToPath(new URL("./server.js", import.meta.url))],
    {
      env: {
        ...process.env,
        HOST: "127.0.0.1",
        PORT: "0",
        MOBER_BACKEND_URL: `http://127.0.0.1:${upstream.address().port}`,
      },
      stdio: ["ignore", "pipe", "pipe"],
    },
  );
  t.after(() => child.kill());
  const [chunk] = await once(child.stdout, "data");
  const port = Number(chunk.toString().match(/:(\d+)/)?.[1]);
  assert.ok(port);
  const root = `http://127.0.0.1:${port}`;
  const page = await fetch(root);
  assert.equal(page.status, 200);
  assert.match(await page.text(), /Encontrar bicicletas/);
  const login = await fetch(`${root}/api/auth/login`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: '{"email":"test@example.test"}',
  });
  assert.equal(login.status, 200);
  const availability = await fetch(
    `${root}/api/hubs/availability?latitude=40&longitude=-8`,
    { headers: { Authorization: "Bearer test-token" } },
  );
  assert.equal(availability.status, 200);
  assert.equal(received[0].method, "POST");
  assert.equal(received[0].url, "/api/auth/login");
  assert.match(received[0].body, /test@example.test/);
  assert.equal(
    received[1].url,
    "/api/hubs/availability?latitude=40&longitude=-8",
  );
  assert.equal(received[1].authorization, "Bearer test-token");
  assert.equal((await fetch(`${root}/api/users`)).status, 404);
  assert.equal(received.length, 2);
});
