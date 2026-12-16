/*
 * Gestão da frota (SCRUM-352). O administrador e o operador usam a mesma página, cada um com as ações que a API lhe
 * permite. As regras são do servidor: a página só evita mostrar o que ele recusaria.
 */
export {}; // é um módulo, mesmo sem exportar nada: os testes importam-no

const { api, el, showMsg } = Mober;
const $ = (id) => document.getElementById(id);

const STATUSES = {
  DISPONIVEL: ["Disponível", "ok"], RESERVADA: ["Reservada", ""], EM_USO: ["Em uso", ""],
  SUSPEITA_AVARIA: ["Suspeita de avaria", "bad"], MANUTENCAO: ["Em manutenção", "warn"], RETIRADA: ["Retirada", ""],
};

let hubs = [];
let bikes = [];

const compare = (a, b) => a.localeCompare(b, "pt", { numeric: true });
const option = (value, label) => el("option", { value }, label);
const hubName = (identifier) => hubs.find((hub) => hub.identifier === identifier)?.name || identifier;
const battery = (percent) => percent === null ? "Desconhecida" : `${String(percent).replace(".", ",")} %`;

function statusBadge(status) {
  const [label, style] = STATUSES[status] || [status, ""];
  return el("span", { class: `badge ${style}` }, label);
}

// ---------- Listas ----------

/** Troca as opções e mantém a escolha atual, se ainda existir. */
function setOptions(select, options) {
  const current = select.value;
  select.replaceChildren(...options);
  select.value = options.some((item) => item.value === current) ? current : "";
}

function fillTable(id, rows, emptyText) {
  $(id).replaceChildren(...(rows.length ? rows : [el("tr", {}, el("td", { colspan: 5, class: "muted" }, emptyText))]));
}

function bikeRow(bike) {
  return el("tr", {},
    el("td", {}, el("strong", {}, bike.fleetId)),
    el("td", {}, bike.hubIdentifier ? hubName(bike.hubIdentifier) : "Fora de um hub"),
    el("td", {}, statusBadge(bike.status)),
    el("td", {}, battery(bike.batteryPercent)),
    el("td", {}, bike.eligibleForBooking ? "Sim" : "Não"));
}

function renderBikes() {
  const text = $("f-text").value.trim().toLowerCase();
  const status = $("f-status").value;
  const hub = $("f-hub").value;
  const visible = bikes.filter((bike) => bike.fleetId.toLowerCase().includes(text)
    && (!status || bike.status === status) && (!hub || bike.hubIdentifier === hub));
  $("count").textContent = visible.length;
  fillTable("bikes-body", visible.map(bikeRow), "Nenhuma bicicleta encontrada.");
}

function hubRow(hub) {
  return el("tr", {},
    el("td", {}, el("strong", {}, hub.name), el("div", { class: "muted" }, hub.identifier)),
    el("td", {}, el("span", { class: `badge ${hub.active ? "ok" : "bad"}` }, hub.active ? "Ativo" : "Inativo")),
    el("td", {}, `${hub.occupied} / ${hub.capacity}`),
    el("td", {}, hub.freeSlots),
    el("td", {}, hub.eligibleBicycles));
}

async function reload() {
  try {
    const [newHubs, newBikes] = await Promise.all([api.listHubs(), api.listBicycles()]);
    hubs = newHubs.sort((a, b) => compare(a.name, b.name));
    bikes = newBikes.sort((a, b) => compare(a.fleetId, b.fleetId));
    setOptions($("f-hub"), [option("", "Todos"), ...hubs.map((hub) => option(hub.identifier, hub.name))]);
    fillTable("hubs-body", hubs.map(hubRow), "Ainda não há hubs registados.");
    renderBikes();
    showMsg("load-msg", "");
  } catch (e) {
    showMsg("load-msg", `Não foi possível carregar a frota: ${e.message}`);
  }
}

// ---------- Arranque ----------

Mober.renderNav("fleet.html");
const session = Mober.requireRole("ADMIN", "OPERATOR");
if (session) {
  $("f-status").append(...Object.entries(STATUSES).map(([status, [label]]) => option(status, label)));
  $("f-text").addEventListener("input", renderBikes);
  $("f-status").addEventListener("change", renderBikes);
  $("f-hub").addEventListener("change", renderBikes);
  $("reload-btn").addEventListener("click", reload);
  void reload();
}
