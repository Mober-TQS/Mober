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
let ridesLoaded = false;
let paymentsLoaded = false;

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

function isHistoricalDepositHold(payment) {
  return payment.type === "DEPOSIT_HOLD" &&
    (payment.status === "RELEASED" || payment.status === "CAPTURED");
}

function renderSummary() {
  $("stat-rides").textContent = ridesLoaded ? String(rides.length) : "—";

  if (!paymentsLoaded) {
    $("stat-spent").textContent = "—";
    $("stat-deposits-active").textContent = "—";
    $("stat-deposits-released").textContent = "—";
    return;
  }

  const totalSpent = payments.reduce((sum, p) => {
    if (p.status !== "SUCCEEDED") return sum;
    if (p.type === "RIDE_CHARGE" || p.type === "RESERVATION_FEE") {
      return sum + Number(p.amount || 0);
    }
    if (p.type === "RESERVATION_REFUND") {
      return sum - Number(p.amount || 0);
    }
    return sum;
  }, 0);
  const activeDeposits = payments.filter((p) => p.type === "DEPOSIT_HOLD" && p.status === "AUTHORIZED").length;
  const releasedDeposits = payments.filter((p) => p.type === "DEPOSIT_HOLD" && p.status === "RELEASED").length;

  $("stat-spent").textContent = formatMoney(totalSpent);
  $("stat-deposits-active").textContent = String(activeDeposits);
  $("stat-deposits-released").textContent = String(releasedDeposits);
}

function renderRides() {
  const body = $("rides-body");
  if (!ridesLoaded) {
    body.replaceChildren(el("tr", {}, el("td", { colspan: 9, class: "muted" }, "Não foi possível carregar as viagens.")));
    return;
  }

  const statusFilter = $("ride-status-filter").value;
  const visible = rides.filter((ride) => !statusFilter || ride.paymentStatus === statusFilter);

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
  const body = $("payments-body");
  if (!paymentsLoaded) {
    body.replaceChildren(el("tr", {}, el("td", { colspan: 5, class: "muted" }, "Não foi possível carregar os pagamentos.")));
    return;
  }

  const typeFilter = $("payment-type-filter").value;
  const statusFilter = $("payment-status-filter").value;
  const visible = payments.filter((payment) => {
    const effectiveStatus = isHistoricalDepositHold(payment) ? "HISTORICAL_AUTHORIZED" : payment.status;
    return (!typeFilter || payment.type === typeFilter) &&
      (!statusFilter || effectiveStatus === statusFilter);
  });

  if (visible.length === 0) {
    const emptyText = payments.length === 0
      ? "Ainda não existem pagamentos ou cauções registados."
      : "Nenhum pagamento encontrado para os filtros selecionados.";
    body.replaceChildren(el("tr", {}, el("td", { colspan: 5, class: "muted" }, emptyText)));
    return;
  }

  body.replaceChildren(...visible.map((payment) => {
    const statusCell = isHistoricalDepositHold(payment)
      ? el("span", { class: "badge neutral" }, "Autorizada")
      : statusBadge(PAYMENT_EVENT_STATUS, payment.status);
    return el("tr", {},
      el("td", {}, formatDate(payment.createdAt)),
      el("td", {}, PAYMENT_TYPE_LABELS[payment.type] || payment.type || "—"),
      el("td", {}, formatMoney(payment.amount)),
      el("td", {}, statusCell),
      el("td", {}, paymentReference(payment)));
  }));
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
      ridesLoaded = true;
    } else {
      rides = [];
      ridesLoaded = false;
      errors.push(ridesResult.reason?.message || "Erro ao carregar viagens.");
    }

    if (paymentsResult.status === "fulfilled") {
      payments = Array.isArray(paymentsResult.value) ? paymentsResult.value : [];
      paymentsLoaded = true;
    } else {
      payments = [];
      paymentsLoaded = false;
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
