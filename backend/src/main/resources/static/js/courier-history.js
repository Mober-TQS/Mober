/*
 * Painel do estafeta: histórico de viagens concluídas, pagamentos e cauções (SCRUM-359).
 */
const { api, el, formatDate, showMsg } = Mober;
const $ = (id) => document.getElementById(id);

const PAYMENT_STATUS = {
  SUCCEEDED: { cls: "ok", label: "Pago" },
  FAILED: { cls: "bad", label: "Falhado" },
};

const DEPOSIT_STATUS = {
  AUTHORIZED: { cls: "warn", label: "Ativa" },
  RELEASED: { cls: "ok", label: "Libertada" },
  CAPTURED: { cls: "bad", label: "Retida" },
  NONE: { cls: "", label: "Sem caução" },
};

const PAYMENT_EVENT_STATUS = {
  ...DEPOSIT_STATUS,
  ...PAYMENT_STATUS,
};

const PAYMENT_TYPE_LABELS = {
  RIDE_CHARGE: "Viagem",
  RESERVATION_FEE: "Taxa de reserva",
  RESERVATION_REFUND: "Reembolso de reserva",
  DEPOSIT_HOLD: "Autorização de caução",
  DEPOSIT_RELEASE: "Libertação de caução",
  DEPOSIT_CAPTURE: "Retenção de caução",
};

let rides = [];
let payments = [];

function formatMoney(value) {
  if (value === null || value === undefined || Number.isNaN(Number(value))) return "—";
  return Number(value).toFixed(2).replace(".", ",") + " €";
}

function formatDistance(value) {
  if (value === null || value === undefined || Number.isNaN(Number(value))) return "—";
  return Number(value).toFixed(2).replace(".", ",") + " km";
}

function statusBadge(map, value) {
  const entry = map[value];
  const cls = entry && entry.cls ? "badge " + entry.cls : "badge";
  return el("span", { class: cls }, entry ? entry.label : (value || "—"));
}

function hubLabel(hub, fallback) {
  if (!hub) return fallback;
  return hub.name || hub.identifier || fallback;
}

function paymentReference(payment) {
  if (payment.usageId !== null && payment.usageId !== undefined) return "Viagem #" + payment.usageId;
  if (payment.reservationId !== null && payment.reservationId !== undefined) return "Reserva #" + payment.reservationId;
  return "—";
}

function renderSummary() {
  const totalSpent = rides.reduce((sum, ride) => sum + Number(ride.totalCost || 0), 0);
  const activeDeposits = rides.filter((ride) => ride.depositStatus === "AUTHORIZED").length;
  const releasedDeposits = rides.filter((ride) => ride.depositStatus === "RELEASED").length;

  $("stat-rides").textContent = String(rides.length);
  $("stat-spent").textContent = formatMoney(totalSpent);
  $("stat-deposits-active").textContent = String(activeDeposits);
  $("stat-deposits-released").textContent = String(releasedDeposits);
}

function renderRides() {
  const statusFilter = $("ride-status-filter").value;
  const visible = rides.filter((ride) => !statusFilter || ride.paymentStatus === statusFilter);
  const body = $("rides-body");

  if (visible.length === 0) {
    const emptyText = rides.length === 0
      ? "Ainda não tens viagens concluídas."
      : "Nenhuma viagem encontrada para o filtro selecionado.";
    body.replaceChildren(el("tr", {}, el("td", { colspan: 9, class: "muted" }, emptyText)));
    return;
  }

  body.replaceChildren(...visible.map((ride) => {
    const depositCell = el("td", {},
      ride.depositStatus && ride.depositStatus !== "NONE"
        ? [formatMoney(ride.depositAmount), " ", statusBadge(DEPOSIT_STATUS, ride.depositStatus)]
        : statusBadge(DEPOSIT_STATUS, ride.depositStatus || "NONE"));

    return el("tr", {},
      el("td", {}, formatDate(ride.startedAt)),
      el("td", {}, formatDate(ride.endedAt)),
      el("td", {}, ride.bicycleFleetId || "—"),
      el("td", {}, hubLabel(ride.pickupHub, "—")),
      el("td", {}, hubLabel(ride.returnHub, "Devolução por avaria")),
      el("td", {}, formatDistance(ride.distanceKm)),
      el("td", {}, formatMoney(ride.totalCost)),
      el("td", {}, statusBadge(PAYMENT_STATUS, ride.paymentStatus)),
      depositCell);
  }));
}

function renderPayments() {
  const typeFilter = $("payment-type-filter").value;
  const statusFilter = $("payment-status-filter").value;
  const visible = payments.filter((payment) =>
    (!typeFilter || payment.type === typeFilter) &&
    (!statusFilter || payment.status === statusFilter));
  const body = $("payments-body");

  if (visible.length === 0) {
    const emptyText = payments.length === 0
      ? "Ainda não existem pagamentos ou cauções registados."
      : "Nenhum pagamento encontrado para os filtros selecionados.";
    body.replaceChildren(el("tr", {}, el("td", { colspan: 5, class: "muted" }, emptyText)));
    return;
  }

  body.replaceChildren(...visible.map((payment) =>
    el("tr", {},
      el("td", {}, formatDate(payment.createdAt)),
      el("td", {}, PAYMENT_TYPE_LABELS[payment.type] || payment.type || "—"),
      el("td", {}, formatMoney(payment.amount)),
      el("td", {}, statusBadge(PAYMENT_EVENT_STATUS, payment.status)),
      el("td", {}, paymentReference(payment)))));
}

async function loadHistory() {
  const reloadBtn = $("reload-btn");
  reloadBtn.disabled = true;
  showMsg("msg", "");

  try {
    const [ridesResult, paymentsResult] = await Promise.allSettled([
      api.completedRides(),
      api.payments(),
    ]);

    const errors = [];
    if (ridesResult.status === "fulfilled") {
      rides = Array.isArray(ridesResult.value) ? ridesResult.value : [];
    } else {
      rides = [];
      errors.push(ridesResult.reason?.message || "Erro ao carregar viagens.");
    }

    if (paymentsResult.status === "fulfilled") {
      payments = Array.isArray(paymentsResult.value) ? paymentsResult.value : [];
    } else {
      payments = [];
      errors.push(paymentsResult.reason?.message || "Erro ao carregar pagamentos.");
    }

    renderSummary();
    renderRides();
    renderPayments();

    if (errors.length > 0) {
      showMsg("msg", errors.join(" "));
    }
  } finally {
    reloadBtn.disabled = false;
  }
}

Mober.renderNav("courier-history.html");
if (Mober.requireRole("COURIER")) {
  $("ride-status-filter").addEventListener("change", renderRides);
  $("payment-type-filter").addEventListener("change", renderPayments);
  $("payment-status-filter").addEventListener("change", renderPayments);
  $("reload-btn").addEventListener("click", () => { void loadHistory(); });
  void loadHistory();
}

export {};
