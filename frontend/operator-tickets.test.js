import test from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { JSDOM } from "jsdom";

const staticDir = new URL("../backend/src/main/resources/static/", import.meta.url);
const html = await readFile(new URL("operator-tickets.html", staticDir), "utf8");
const apiScript = await readFile(new URL("js/api.js", staticDir), "utf8");

test("uma nova avaria obriga o operador a reler o ticket antes de confirmar o fecho", async (t) => {
  const { window } = new JSDOM(html, {
    url: "http://localhost:8080/operator-tickets.html",
    runScripts: "outside-only",
  });
  t.after(() => window.close());
  const $ = (id) => window.document.getElementById(id);
  $("close-card").scrollIntoView = () => {};
  const user = { id: 9, name: "Operador", role: "OPERATOR" };
  window.sessionStorage.setItem("mober-session", JSON.stringify({ token: "test-token", user }));
  const ticket = {
    id: 42, fleetId: "bike-1", type: "AVARIA", status: "EM_CURSO", assignee: user,
    description: "Pneu furado", descriptionVersion: 0, dueAt: "2026-01-01T10:00:00Z",
  };
  const versions = [];
  window.fetch = async (url, options) => {
    if (url === "/api/tickets/42/close" && options.method === "PATCH") {
      versions.push(JSON.parse(options.body).descriptionVersion);
      if (versions.length === 1) {
        ticket.descriptionVersion++;
        ticket.description += "\nTambém: Travões gastos";
        return Response.json({ detail: "O ticket foi atualizado." }, { status: 409 });
      }
      ticket.status = "CONCLUIDO";
      return Response.json(ticket);
    }
    return Response.json(url === "/api/tickets" ? [ticket] : []);
  };
  const script = window.document.querySelector('script[type="module"]').textContent;
  await window.eval(`${apiScript}\n(async () => { ${script} })()`);
  $("f-scope").value = "MINE";
  $("f-scope").dispatchEvent(new window.Event("change"));
  async function closeTicket(notes) {
    $("tickets-body").querySelector("button").click();
    $("close-notes").value = notes;
    $("close-submit").click();
    await new Promise((resolve) => setImmediate(resolve));
  }

  await closeTicket("Pneu reparado");
  assert.deepEqual(versions, [0]);
  assert.ok($("close-card").classList.contains("hidden"));
  assert.match($("tickets-msg").textContent, /O ticket foi atualizado/);
  assert.match($("tickets-body").textContent, /Travões gastos/);

  await closeTicket("Pneu e travões reparados");
  assert.deepEqual(versions, [0, 1]);
  assert.match($("tickets-msg").textContent, /Ticket #42 fechado/);
});
