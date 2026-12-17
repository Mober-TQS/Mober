import test from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { JSDOM, VirtualConsole } from "jsdom";

const staticDir = new URL("../backend/src/main/resources/static/", import.meta.url);
const html = await readFile(new URL("admin-pricing.html", staticDir), "utf8");
const apiScript = await readFile(new URL("js/api.js", staticDir), "utf8");
const flush = () => new Promise((resolve) => setImmediate(resolve));
const response = (status, body) => ({
  status,
  ok: status >= 200 && status < 300,
  json: async () => body,
});
const tariffs = (depositAmount = 10.0, pricePerKm = 0.07) => response(200, { depositAmount, pricePerKm });

let sequence = 0;
const openWindows = [];
test.afterEach(() => { while (openWindows.length) openWindows.pop().close(); });

async function setup({ role = "ADMIN", loggedIn = true, get = () => tariffs(), put = () => tariffs() } = {}) {
  // O jsdom não navega: cada redirecionamento chega aqui como "not implemented"
  const redirects = [];
  const virtualConsole = new VirtualConsole();
  virtualConsole.on("jsdomError", (error) => redirects.push(error.message));
  const dom = new JSDOM(html, {
    url: "http://localhost:8080/admin-pricing.html",
    runScripts: "outside-only",
    virtualConsole,
  });
  openWindows.push(dom.window);
  if (loggedIn)
    dom.window.sessionStorage.setItem(
      "mober-session",
      JSON.stringify({ token: "test-token", user: { id: 9, name: "Helena", role } }),
    );
  const calls = [];
  dom.window.fetch = async (url, options = {}) => {
    calls.push({ url: String(url), ...options });
    return options.method === "PUT" ? put() : get();
  };
  globalThis.Mober = dom.window.eval(`${apiScript};Mober`);
  globalThis.window = dom.window;
  globalThis.document = dom.window.document;
  await import(new URL(`js/admin-pricing.js?test=${sequence++}`, staticDir));
  await flush();

  const $ = (id) => dom.window.document.getElementById(id);
  const save = async (deposit, price) => {
    $("deposit-amount").value = deposit;
    $("price-per-km").value = price;
    $("pricing-save").click();
    await flush();
  };
  const puts = () => calls.filter((call) => call.method === "PUT");
  return { dom, $, save, calls, puts, redirects };
}

test("o administrador vê os valores em vigor, com o preço a 3 casas, também nos campos", async () => {
  const { $, dom, calls } = await setup({ get: () => tariffs(12.5, 0.001) });

  assert.equal(calls[0].url, "/api/pricing");
  assert.equal(calls[0].headers.Authorization, "Bearer test-token");
  assert.equal($("current-deposit").textContent, "12,50 €");
  assert.equal($("current-price").textContent, "0,001 €/km");
  assert.equal($("deposit-amount").value, "12,50");
  assert.equal($("price-per-km").value, "0,001");

  for (const [id, label] of [["deposit-amount", /caução/i], ["price-per-km", /preço por quilómetro/i]]) {
    const input = $(id);
    assert.match(input.labels[0].textContent, label);
    assert.equal(input.type, "text");
    assert.equal(input.getAttribute("inputmode"), "decimal");
    // Sem regras no browser: quem valida é o servidor
    for (const rule of ["required", "pattern", "min", "max", "step", "maxlength"])
      assert.equal(input.hasAttribute(rule), false, `${id} ${rule}`);
  }
  assert.equal($("pricing-msg").getAttribute("role"), "status");
  assert.match(dom.window.document.querySelector("main").textContent, /próximas reservas e levantamentos/);
});

test("envia o que foi escrito como texto, trocando só a vírgula por ponto", async () => {
  for (const [typed, sent] of [
    [["12,50", "0,095"], ["12.50", "0.095"]],
    [["12.50", "0.095"], ["12.50", "0.095"]],
    // Sem passar por Number(): as casas chegam ao servidor, que as recusa
    [["1.000", "12,500"], ["1.000", "12.500"]],
    [["1,000", " 1.000,50 "], ["1.000", "1.000.50"]],
    // Os limites são do servidor: a página não filtra nada
    [["", "abc"], ["", "abc"]],
  ]) {
    const { save, puts } = await setup();
    await save(...typed);

    assert.equal(puts().length, 1, typed.join(" / "));
    assert.equal(puts()[0].url, "/api/pricing");
    assert.equal(puts()[0].body, JSON.stringify({ depositAmount: sent[0], pricePerKm: sent[1] }));
  }
});

test("depois de guardar mostra os valores devolvidos pelo servidor", async () => {
  let answer;
  const { $, save, puts } = await setup({ put: () => new Promise((resolve) => (answer = resolve)) });

  await save("19,99", "0,099");
  // Enquanto guarda, não deixa guardar outra vez
  assert.equal($("pricing-save").disabled, true);
  $("pricing-save").click();
  await flush();
  assert.equal(puts().length, 1);
  answer(tariffs(20, 0.1));
  await flush();
  assert.equal($("pricing-save").disabled, false);

  assert.equal($("current-deposit").textContent, "20,00 €");
  assert.equal($("current-price").textContent, "0,100 €/km");
  assert.equal($("deposit-amount").value, "20,00");
  assert.equal($("price-per-km").value, "0,100");
  assert.match($("pricing-msg").textContent, /guardad/i);
  assert.match($("pricing-msg").className, /\bok\b/);
});

test("um erro do servidor é mostrado sem apagar o que foi escrito nem os valores em vigor", async () => {
  const detail = "O valor da caução tem de ser superior a 0, com até 8 dígitos inteiros e 2 casas decimais.";
  const { $, save } = await setup({ put: () => response(400, { detail }) });

  await save("1.000", "0,07");

  assert.equal($("pricing-msg").textContent, detail);
  assert.match($("pricing-msg").className, /\berror\b/);
  assert.equal($("deposit-amount").value, "1.000");
  assert.equal($("price-per-km").value, "0,07");
  assert.equal($("current-deposit").textContent, "10,00 €");
  assert.equal($("pricing-save").disabled, false);
});

test("só deixa guardar depois de carregar, e a resposta não apaga o que já foi escrito", async () => {
  let answer;
  const { $ } = await setup({ get: () => new Promise((resolve) => (answer = resolve)) });
  assert.equal($("pricing-save").disabled, true);
  $("deposit-amount").value = "25";

  answer(tariffs());
  await flush();

  assert.equal($("pricing-save").disabled, false);
  assert.equal($("deposit-amount").value, "25");
  assert.equal($("price-per-km").value, "0,070");
});

test("se não conseguir ler as tarifas mostra o erro e continua a deixar guardar", async () => {
  const { $ } = await setup({ get: () => response(503) });

  assert.match($("pricing-msg").textContent, /indisponível/);
  assert.equal($("current-deposit").textContent, "—");
  assert.equal($("pricing-save").disabled, false);
});

test("só o administrador usa a página e tem a ligação Tarifas no menu", async () => {
  for (const options of [{ role: "COURIER" }, { role: "OPERATOR" }, { loggedIn: false }]) {
    const { redirects, calls } = await setup(options);

    assert.equal(redirects.length, 1, JSON.stringify(options));
    assert.match(redirects[0], /navigation/i);
    assert.equal(calls.length, 0);
  }

  const { $, dom } = await setup();
  const link = $("topbar").querySelector('nav a[href="admin-pricing.html"]');
  assert.equal(link.textContent, "Tarifas");
  assert.equal(link.getAttribute("aria-current"), "page");

  for (const role of ["COURIER", "OPERATOR"]) {
    dom.window.sessionStorage.setItem("mober-session", JSON.stringify({ token: "t", user: { id: 1, name: "x", role } }));
    globalThis.Mober.renderNav("profile.html");
    assert.equal($("topbar").querySelector('a[href="admin-pricing.html"]'), null, role);
    // a conta abre-se pelo nome do utilizador, não por um item "Perfil" no menu
    assert.equal($("topbar").querySelector('nav a[href="profile.html"]'), null, role);
    const account = $("topbar").querySelector('.who a[href="profile.html"]');
    assert.equal(account.textContent, "x", role);
    assert.equal(account.getAttribute("aria-current"), "page", role);
  }
});
