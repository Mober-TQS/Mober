/*
 * Gestão da frota (SCRUM-352). O administrador e o operador usam a mesma página, cada um com as ações que a API lhe
 * permite. As regras são do servidor: a página só evita mostrar o que ele recusaria.
 */
export {}; // é um módulo, mesmo sem exportar nada: os testes importam-no

const { api, el, formatDate, showMsg } = Mober;
const $ = (id) => document.getElementById(id);

const STATUSES = {
  DISPONIVEL: ["Disponível", "ok"], RESERVADA: ["Reservada", ""], EM_USO: ["Em uso", ""],
  SUSPEITA_AVARIA: ["Suspeita de avaria", "bad"], MANUTENCAO: ["Em manutenção", "warn"], RETIRADA: ["Retirada", ""],
};

/** O estado em que cada ação do painel é possível e quem a pode pedir (BR-INV-05 a BR-INV-07, BR-INV-09 e BR-INV-11 a BR-INV-13). */
const ACTIONS = {
  "move-form": { from: ["DISPONIVEL"], roles: ["ADMIN", "OPERATOR"] },
  "battery-form": { from: ["DISPONIVEL"], roles: ["ADMIN", "OPERATOR"] },
  "activate-form": { from: ["MANUTENCAO"], roles: ["ADMIN"] },
  "deactivate-box": { from: ["DISPONIVEL"], roles: ["ADMIN"] },
  "retire-box": { from: ["DISPONIVEL", "MANUTENCAO"], roles: ["ADMIN"] },
};

let hubs = [];
let bikes = [];
let managed = null; // a bicicleta aberta no painel, tal como a página a mostra
let reviews = [];
let confirming = null; // o requestId do levantamento cuja confirmação está a ser pedida
let reviewBusy = false;
let reviewsLoadFailed = false; // a mensagem dos levantamentos é um erro de carregamento

Mober.renderNav("fleet.html");
const session = Mober.requireRole("ADMIN", "OPERATOR");

const compare = (a, b) => a.localeCompare(b, "pt", { numeric: true });
const option = (value, label) => el("option", { value }, label);
const hubName = (identifier) => hubs.find((hub) => hub.identifier === identifier)?.name || identifier;
const battery = (percent) => percent === null ? "Desconhecida" : `${String(percent).replace(".", ",")} %`;

const allowedActions = (bike) => Object.keys(ACTIONS).filter((id) =>
  ACTIONS[id].from.includes(bike.status) && ACTIONS[id].roles.includes(session.user.role));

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

/** Só os hubs que podem receber uma bicicleta. A primeira opção não tem valor: é preciso escolher. */
function setDestinations(select, origin = null) {
  const options = hubs.filter((hub) => hub.active && hub.freeSlots > 0 && hub.identifier !== origin)
    .map((hub) => option(hub.identifier, `${hub.name} (vagas livres: ${hub.freeSlots})`));
  setOptions(select, [option("", options.length ? "Escolher hub" : "Nenhum hub ativo com vagas"), ...options]);
}

function fillTable(id, rows, columns, emptyText) {
  $(id).replaceChildren(...(rows.length ? rows : [el("tr", {}, el("td", { colspan: columns, class: "muted" }, emptyText))]));
}

function manageButton({ fleetId }) {
  return el("button", {
    type: "button", class: "ghost", "data-bike": fleetId, "aria-label": `Gerir bicicleta ${fleetId}`,
    onclick: () => openPanel(fleetId),
  }, "Gerir");
}

function bikeRow(bike) {
  return el("tr", {},
    el("td", {}, el("strong", {}, bike.fleetId)),
    el("td", {}, bike.hubIdentifier ? hubName(bike.hubIdentifier) : "Fora de um hub"),
    el("td", {}, statusBadge(bike.status)),
    el("td", {}, battery(bike.batteryPercent)),
    el("td", {}, bike.eligibleForBooking ? "Sim" : "Não"),
    el("td", {}, allowedActions(bike).length ? manageButton(bike) : "—"));
}

function renderBikes() {
  const text = $("f-text").value.trim().toLowerCase();
  const status = $("f-status").value;
  const hub = $("f-hub").value;
  const visible = bikes.filter((bike) => bike.fleetId.toLowerCase().includes(text)
    && (!status || bike.status === status) && (!hub || bike.hubIdentifier === hub));
  $("count").textContent = visible.length;
  fillTable("bikes-body", visible.map(bikeRow), 6, "Nenhuma bicicleta encontrada.");
}

function hubRow(hub) {
  return el("tr", {},
    el("td", {}, el("strong", {}, hub.name), el("div", { class: "muted" }, hub.identifier)),
    el("td", {}, el("span", { class: `badge ${hub.active ? "ok" : "bad"}` }, hub.active ? "Ativo" : "Inativo")),
    el("td", {}, `${hub.occupied} / ${hub.capacity}`),
    el("td", {}, hub.freeSlots),
    el("td", {}, hub.eligibleBicycles));
}

/** Atualiza a frota e os levantamentos por verificar; cada lista mostra o seu próprio erro. */
function reload() {
  return Promise.all([loadFleet(), loadReviews()]);
}

async function loadFleet() {
  try {
    const [newHubs, newBikes] = await Promise.all([api.listHubs(), api.listBicycles()]);
    hubs = newHubs.sort((a, b) => compare(a.name, b.name));
    bikes = newBikes.sort((a, b) => compare(a.fleetId, b.fleetId));
    setOptions($("f-hub"), [option("", "Todos"), ...hubs.map((hub) => option(hub.identifier, hub.name))]);
    setDestinations($("bike-hub"));
    fillTable("hubs-body", hubs.map(hubRow), 5, "Ainda não há hubs registados.");
    renderBikes();
    showMsg("load-msg", "");
  } catch (e) {
    showMsg("load-msg", `Não foi possível carregar a frota: ${e.message}`);
  }
}

// ---------- Levantamentos por verificar (MANUAL_REVIEW) ----------

function reviewActions(review) {
  const label = `bicicleta ${review.bicycleFleetId}`;
  if (confirming !== review.requestId) {
    return el("button", {
      type: "button", class: "ghost", "data-review": review.requestId, "aria-label": `Confirmar bloqueio da ${label}`,
      disabled: reviewBusy || undefined, onclick: () => askToConfirm(review.requestId),
    }, "Confirmar bloqueio");
  }
  return el("div", { class: "actions" },
    el("span", {}, "Está no posto e bloqueada?"),
    el("button", {
      type: "button", "data-review-yes": review.requestId, "aria-label": `Sim, libertar a ${label}`,
      disabled: reviewBusy || undefined, onclick: () => confirmSecured(review),
    }, "Sim, libertar"),
    el("button", {
      type: "button", class: "ghost", "data-review-no": review.requestId, disabled: reviewBusy || undefined,
      onclick: () => askToConfirm(null),
    }, "Cancelar"));
}

function reviewRow(review) {
  return el("tr", {},
    el("td", {}, el("strong", {}, review.bicycleFleetId)),
    el("td", {}, review.hub ? review.hub.name : "Fora de um hub"),
    el("td", {}, formatDate(review.createdAt)),
    el("td", {}, reviewActions(review)));
}

function renderReviews() {
  $("reviews-count").textContent = reviews.length;
  fillTable("reviews-body", reviews.map(reviewRow), 4, "Nenhum levantamento por verificar.");
}

/** A linha é redesenhada: o foco passa para o botão que a substitui, para quem usa o teclado não o perder. */
function askToConfirm(requestId) {
  if (reviewBusy) return;
  const previous = confirming;
  confirming = requestId;
  renderReviews();
  const target = requestId === null
    ? $("reviews-body").querySelector(`button[data-review="${previous}"]`)
    : $("reviews-body").querySelector(`button[data-review-no="${requestId}"]`);
  if (target) target.focus();
}

async function loadReviews() {
  try {
    reviews = await api.listPickupReviews();
    if (!reviews.some((review) => review.requestId === confirming)) confirming = null;
    renderReviews();
    // Só apaga o erro de carregamento: a mensagem de uma confirmação acabada de fazer fica
    if (reviewsLoadFailed) showMsg("reviews-msg", "");
    reviewsLoadFailed = false;
  } catch (e) {
    reviewsLoadFailed = true;
    showMsg("reviews-msg", `Não foi possível carregar os levantamentos por verificar: ${e.message}`);
  }
}

/** Só depois de verificar no posto: liberta a bicicleta e a caução, e não se pode desfazer. */
async function confirmSecured({ requestId, bicycleFleetId }) {
  reviewBusy = true;
  renderReviews();
  showMsg("reviews-msg", "");
  try {
    await api.confirmPickupSecured(requestId);
    confirming = null;
    showMsg("reviews-msg", `Bloqueio da bicicleta ${bicycleFleetId} confirmado: a bicicleta e a caução foram libertadas.`, true);
  } catch (e) {
    showMsg("reviews-msg", e.message);
  } finally {
    reviewBusy = false;
    await reload();
    // Se o levantamento continua na lista, o foco volta à sua linha
    const row = $("reviews-body").querySelector(`button[data-review-yes="${requestId}"], button[data-review="${requestId}"]`);
    if (row) row.focus();
  }
}

// ---------- Registo (ADMIN) ----------

/** Envia o formulário uma vez de cada vez. Numa recusa mantém o que foi escrito. */
async function register(event, messageId, send, success) {
  event.preventDefault();
  const form = event.target;
  const button = form.querySelector("button");
  button.disabled = true;
  showMsg(messageId, "");
  try {
    await send();
    showMsg(messageId, success, true);
    form.reset();
    await reload();
  } catch (e) {
    showMsg(messageId, e.message);
    if (e.status === 409) await reload(); // a lista mostrada já não corresponde ao servidor
  } finally {
    button.disabled = false;
  }
}

function registerBike(event) {
  const fleetId = $("bike-identifier").value;
  return register(event, "bike-msg", () => api.registerBicycle(fleetId, $("bike-hub").value),
    `Bicicleta ${fleetId} registada.`);
}

function registerHub(event) {
  const hub = {
    identifier: $("hub-identifier").value,
    name: $("hub-name").value,
    latitude: Number($("hub-latitude").value),
    longitude: Number($("hub-longitude").value),
    capacity: Number($("hub-capacity").value),
  };
  return register(event, "hub-msg", () => api.createHub(hub), `Hub ${hub.name} registado.`);
}

// ---------- Gerir uma bicicleta ----------

let busy = false;

function setBusy(value) {
  busy = value;
  $("manage-card").querySelectorAll("button").forEach((button) => { button.disabled = value; });
}

function askToRetire(asking) {
  $("retire-btn").hidden = asking;
  $("retire-confirm").hidden = !asking;
}

/** Mostra no painel a bicicleta como está na última lista recebida, só com as ações possíveis nesse estado. */
function renderPanel(fleetId) {
  managed = bikes.find((bike) => bike.fleetId === fleetId);
  const allowed = allowedActions(managed);
  const place = managed.hubIdentifier ? hubName(managed.hubIdentifier) : "Fora de um hub";
  $("manage-title").textContent = `Gerir bicicleta ${fleetId}`;
  $("manage-state").replaceChildren(statusBadge(managed.status), ` ${place} · Bateria: ${battery(managed.batteryPercent)}`);
  Object.keys(ACTIONS).forEach((id) => { $(id).hidden = !allowed.includes(id); });
  $("manage-none").hidden = allowed.length > 0;
  setDestinations($("move-hub"), managed.hubIdentifier);
  setDestinations($("activate-hub"));
  askToRetire(false);
}

function openPanel(fleetId) {
  if (busy) return; // a resposta em falta ainda é da bicicleta aberta
  showMsg("bikes-msg", "");
  showMsg("manage-msg", "");
  ["move-form", "battery-form", "activate-form"].forEach((id) => $(id).reset());
  renderPanel(fleetId);
  $("manage-card").hidden = false;
  $("manage-title").focus();
}

/** Devolve o foco à linha da bicicleta ou, se ela já não tiver ações, ao título da lista. */
function closePanel() {
  const row = [...$("bikes-body").querySelectorAll("button")].find((button) => button.dataset.bike === managed.fleetId);
  managed = null;
  $("manage-card").hidden = true;
  (row || $("bikes-title")).focus();
}

/** Faz o pedido e atualiza as listas. Numa recusa o painel fica aberto, com o motivo dado pelo servidor. */
async function run(send, success) {
  const { fleetId } = managed;
  setBusy(true);
  showMsg("manage-msg", "");
  try {
    await send(managed);
    await reload();
    closePanel();
    showMsg("bikes-msg", `Bicicleta ${fleetId} ${success}.`, true);
  } catch (e) {
    if (e.status === 409) { // o que a página mostrava já não corresponde ao servidor
      await reload();
      renderPanel(fleetId);
    }
    showMsg("manage-msg", e.message);
  } finally {
    setBusy(false);
  }
}

/** A origem é o hub que a página mostrava: se a bicicleta já não estiver lá, o servidor recusa (BR-INV-11). */
function move(event) {
  event.preventDefault();
  const destination = $("move-hub").value;
  return run(({ fleetId, hubIdentifier }) => api.moveBicycle(fleetId, hubIdentifier, destination),
    `movida para ${hubName(destination)}`);
}

function recordBattery(event) {
  event.preventDefault();
  const percent = Number($("battery-percent").value);
  return run(({ fleetId }) => api.recordBattery(fleetId, percent), `com a bateria a ${battery(percent)}`);
}

function activate(event) {
  event.preventDefault();
  const hub = $("activate-hub").value;
  return run(({ fleetId }) => api.changeBicycleStatus(fleetId, "DISPONIVEL", hub), "ativada");
}

// ---------- Arranque ----------

if (session) {
  $("f-status").append(...Object.entries(STATUSES).map(([status, [label]]) => option(status, label)));
  $("f-text").addEventListener("input", renderBikes);
  $("f-status").addEventListener("change", renderBikes);
  $("f-hub").addEventListener("change", renderBikes);
  $("reload-btn").addEventListener("click", reload);
  $("manage-close").addEventListener("click", closePanel);
  $("move-form").addEventListener("submit", move);
  $("battery-form").addEventListener("submit", recordBattery);
  $("activate-form").addEventListener("submit", activate);
  $("deactivate-btn").addEventListener("click", () =>
    run(({ fleetId }) => api.changeBicycleStatus(fleetId, "MANUTENCAO"), "desativada"));
  $("retire-btn").addEventListener("click", () => {
    askToRetire(true);
    $("retire-no").focus();
  });
  $("retire-no").addEventListener("click", () => {
    askToRetire(false);
    $("retire-btn").focus();
  });
  $("retire-yes").addEventListener("click", () =>
    run(({ fleetId }) => api.changeBicycleStatus(fleetId, "RETIRADA"), "retirada"));
  if (session.user.role === "ADMIN") {
    $("bike-card").hidden = false;
    $("hub-card").hidden = false;
    $("bike-form").addEventListener("submit", registerBike);
    $("hub-form").addEventListener("submit", registerHub);
  }
  void reload();
}
