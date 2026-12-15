import { availabilityUrl, requestLocation } from "./location.js";

const $ = (id) => document.getElementById(id);

let location = null;
let hubs = [];
let showAll = false;
let returnMode = false;
let radiusKm = 5;
let loaded = false;
let selectedId = null;
let map;
let markers = [];
let requestId = 0;
let courier = false;
let replacements = false;
const LOW_BATTERY_PERCENT = 15;
const CRITICAL_BATTERY_PERCENT = 5;
const batteryMessages = {
  LOW: "Bateria baixa. Encontra uma bicicleta carregada para trocar.",
  CRITICAL: "Bateria crítica. A assistência elétrica pode estar indisponível. Procura uma bicicleta para trocar.",
};
let lowBatteryRideKey = null;
let lowBatteryHandled = false;
let activeReservation = null;
let reservationKnown = false;
let reservationPending = false;
let reservationRequestId = 0;
let expirationTimer;
let reservationMessage = "";
let reservationError = false;
let activeRide = null;
let rideKnown = false;
let rideRequestId = 0;
let lockBusy = false;
let lockMessage = "";
let lockTone = "";
let faultBusy = false;
let pickup = null;
let pickupBusy = false;
let pickupTimer;
let pickupMessage = "";
let pickupError = false;
let pickupStorageKey;
let pickupStorageAvailable = true;
let returnStorageKey;
let returnBusy = false;
let returnMessage = "";
let returnError = false;
let returnSummary = null;
let retryBusy = false;
let retryMessage = "";
let retryError = false;
let retryPaymentKey = null;
let pricing = null;
let pricingLoading = true;
let pricingRequestId = 0;

const formatEur = (value) => `${Number(value ?? 0).toFixed(2).replace(".", ",")} €`;
const formatKm = (value) => `${Number(value ?? 0).toFixed(2)} km`;
// 3 casas: com 2, o preço mínimo (0,001) apareceria como 0,00
const formatRate = (value) => `${Number(value ?? 0).toFixed(3).replace(".", ",")} €/km`;

// Valores que o estafeta está a ver: os da reserva ativa ou, sem reserva, os em vigor
const shownTerms = () => activeReservation
  ? {
    pricePerKm: activeReservation.pricePerKm,
    depositAmount: activeReservation.depositAmount ?? pricing?.depositAmount,
  }
  : pricing;

// Os mesmos valores, no formato em que são enviados (e guardados) para o servidor os confirmar
const acceptedTerms = (terms) => ({
  expectedPricePerKm: terms.pricePerKm,
  expectedDepositAmount: terms.depositAmount,
});

const notice = (message, error = false) => {
  $("notice").textContent = message;
  $("notice").classList.toggle("error", error);
};

const make = (tag, className, value) => {
  const el = document.createElement(tag);

  if (className) el.className = className;
  if (value !== undefined) el.textContent = value;

  return el;
};

function initializeMap() {
  if (!window.L) {
    $("map-message").hidden = false;
    return;
  }

  map = L.map("map", { zoomControl: false }).setView([40.637, -8.65], 13);
  L.control.zoom({ position: "topright" }).addTo(map);

  const tiles = L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", {
    maxZoom: 19,
    attribution:
      '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>',
  });

  tiles.on("tileerror", () => {
    $("map-message").hidden = false;
  });
  tiles.addTo(map);
}

function render() {
  const visibleHubs = hubs.filter((hub) =>
    (!returnMode || hub.freeSlots > 0) &&
    (!location || showAll || (Number.isFinite(hub.distanceKm) && hub.distanceKm <= radiusKm)));
  $("return-mode").setAttribute("aria-pressed", String(returnMode));
  $("return-mode").textContent = returnMode ? "Procurar bicicletas" : "Encontrar vagas para devolução";
  $("list-intro").textContent = returnMode
    ? "Seleciona um posto com vagas para devolução."
    : "Seleciona um posto para veres as bicicletas disponíveis.";
  $("radius-controls").hidden = !location;
  $("show-all").textContent = showAll ? "Aplicar raio" : "Ver todos os postos";
  $("show-all").setAttribute("aria-pressed", String(showAll));
  $("radius-status").textContent = location && loaded
    ? showAll ? "A mostrar todos os postos." : `Postos até ${radiusKm} km em linha reta.`
    : "";
  $("count").textContent = String(visibleHubs.length);
  $("stations").replaceChildren();
  $("details").hidden = true;

  if (map) {
    markers.forEach((marker) => marker.remove());
    markers = [];
  }

  if (!visibleHubs.length) {
    $("stations").append(
      make("p", "muted", !loaded ? "" : returnMode ? "Não há postos com vagas para devolução." : location && !showAll
        ? replacements ? `Não há bicicletas para troca num raio de ${radiusKm} km. Podes ver todos os postos.`
          : `Não há postos num raio de ${radiusKm} km. Podes ver todos os postos.`
        : replacements ? "Não há bicicletas elegíveis para troca." : "Não há postos para apresentar."),
    );
    return;
  }

  const bounds = [];

  visibleHubs.forEach((hub) => {
    const button = make(
      "button",
      `station${hub.identifier === selectedId ? " selected" : ""}`,
    );
    button.type = "button";
    button.setAttribute("aria-pressed", String(hub.identifier === selectedId));

    const icon = make("span", "station-icon", "◉");
    icon.setAttribute("aria-hidden", "true");

    const text = make("span");
    text.append(
      make("span", "station-name", hub.name),
      make(
        "span",
        "station-meta",
        hub.distanceKm == null
          ? "Posto Möber"
          : `${hub.distanceKm.toFixed(1)} km em linha reta`,
      ),
    );
    button.append(
      icon,
      text,
      make("span", "station-count", returnMode ? `${hub.freeSlots} ${hub.freeSlots === 1 ? "vaga" : "vagas"}` : String(hub.availableCount)),
    );
    button.addEventListener("click", () => selectHub(hub.identifier));
    $("stations").append(button);

    if (
      map &&
      Number.isFinite(Number(hub.latitude)) &&
      Number.isFinite(Number(hub.longitude))
    ) {
      const point = [Number(hub.latitude), Number(hub.longitude)];
      bounds.push(point);

      const marker = L.circleMarker(point, {
        radius: 10,
        color: "#fff",
        weight: 3,
        fillColor: (returnMode ? hub.freeSlots : hub.availableCount) ? "#047857" : "#8a96a3",
        fillOpacity: 1,
      }).addTo(map);
      marker.on("click", () => selectHub(hub.identifier));
      marker.bindTooltip(make("span", "", hub.name));
      markers.push(marker);
    }
  });

  if (map && bounds.length)
    requestAnimationFrame(() => {
      map.invalidateSize();
      map.fitBounds(bounds, { padding: [45, 45], maxZoom: 15 });
    });

  if (visibleHubs.some((hub) => hub.identifier === selectedId)) showDetails();
  renderReturnControls();
}

function selectHub(id) {
  selectedId = id;
  render();
}

function showDetails() {
  const hub = hubs.find((item) => item.identifier === selectedId);
  if (!hub) return;
  const box = $("details");
  box.hidden = false;
  box.replaceChildren(make("h4", "", hub.name));
  if (returnMode) {
    box.append(make("p", "", `${hub.freeSlots} ${hub.freeSlots === 1 ? "vaga disponível" : "vagas disponíveis"}`));
    box.append(make("p", "muted", "A disponibilidade pode mudar. Atualiza antes de te deslocares."));
    if (courier && activeRide && hub.freeSlots > 0) {
      const returnButton = make("button", "", "Devolver neste hub");
      returnButton.type = "button";
      returnButton.disabled = returnBusy;
      returnButton.addEventListener("click", () => returnBike(hub.identifier));
      box.append(returnButton);
    }
    return;
  }
  box.append(
    make(
      "p",
      "",
      `${hub.availableCount} ${hub.availableCount === 1 ? "bicicleta disponível" : "bicicletas disponíveis"}`,
    ),
  );
  if (!hub.bikes.length) {
    box.append(
      make("p", "muted", "Não há bicicletas elegíveis neste posto."),
    );
    return;
  }
  const list = make("ul");
  hub.bikes.forEach((bike) => {
    const item = make("li", "bike-row");
    item.append(make("span", "", `Bicicleta ${bike.fleetId} · ${bike.battery}% de bateria`));
    if (courier) {
      const button = make("button", "", "Reservar");
      button.type = "button";
      button.setAttribute("aria-label", `Reservar bicicleta ${bike.fleetId}`);
      button.disabled = !reservationKnown || reservationPending || !!activeReservation || !pricing;
      button.addEventListener("click", () => reserve(bike.fleetId));
      item.append(button);
      if (!activeReservation) {
        const pickupButton = make("button", "ghost", "Levantar");
        pickupButton.type = "button";
        pickupButton.setAttribute("aria-label", `Levantar bicicleta ${bike.fleetId}`);
        pickupButton.disabled = !reservationKnown || !rideKnown || !pickupStorageAvailable || !!activeRide || !!pickup || pickupBusy || !pricing;
        pickupButton.addEventListener("click", () => startPickup(bike.fleetId));
        item.append(pickupButton);
      }
    }
    list.append(item);
  });
  box.append(list);
  if (courier) {
    const terms = shownTerms();
    const fee = "Reserva: taxa de 5,00 € (descontada na viagem)";
    const unknown = pricingLoading
      ? "A obter o preço e a caução…"
      : "Não foi possível obter o preço e a caução. Atualiza para tentar novamente.";
    box.append(make("p", "muted", Number.isFinite(terms?.depositAmount) && Number.isFinite(terms?.pricePerKm)
      ? `${fee}, caução temporária de ${formatEur(terms.depositAmount)} e ${formatRate(terms.pricePerKm)}.`
      : `${fee}. ${unknown}`));
  }
}

function renderReservation() {
  if (!courier) return;
  const status = $("reservation-status");
  status.replaceChildren();
  if (activeReservation) {
    const date = new Date(activeReservation.expiresAt);
    const fee = activeReservation.reservationFeeAmount ?? 5;
    const depositStatus = activeReservation.depositStatus || "AUTHORIZED";
    status.append(make("p", "", `Bicicleta ${activeReservation.bicycleFleetId} · ${activeReservation.hub.name}`));
    status.append(make("p", "", `Levanta até ${date.toLocaleString("pt-PT")}.`));
    const { depositAmount, pricePerKm } = shownTerms();
    const deposit = Number.isFinite(depositAmount) ? `${formatEur(depositAmount)} (${depositStatus})` : depositStatus;
    status.append(make("p", "", `Taxa de reserva: ${formatEur(fee)} · Caução: ${deposit}.`));
    if (Number.isFinite(pricePerKm)) status.append(make("p", "", `Preço: ${formatRate(pricePerKm)}.`));
    const button = make("button", "", "Levantar bicicleta reservada");
    button.type = "button";
    button.disabled = !rideKnown || !pickupStorageAvailable || !!activeRide || !!pickup || pickupBusy || reservationPending;
    button.addEventListener("click", () => startPickup(activeReservation.bicycleFleetId));
    status.append(button);
  } else if (!reservationMessage) {
    status.append(make("p", "", reservationKnown ? "Não tens uma reserva ativa." : "A consultar a tua reserva…"));
  }
  if (reservationMessage) status.append(make("p", reservationError ? "msg error" : "msg", reservationMessage));
  if (selectedId != null) showDetails();
}

function renderReturnControls() {
  const returnControls = $("ride-return-controls");
  const returnSelect = $("return-hub-select");
  const returnBtn = $("return-ride-btn");
  if (!courier || !rideKnown || !activeRide) {
    returnControls.hidden = true;
    return;
  }
  returnControls.hidden = false;
  const previousSelection = returnSelect.value;
  const eligibleHubs = hubs.filter((hub) => hub.freeSlots > 0);
  returnSelect.replaceChildren();
  if (eligibleHubs.length) {
    eligibleHubs.forEach((hub) => {
      const option = make("option", "", `${hub.name} (${hub.freeSlots} ${hub.freeSlots === 1 ? "vaga" : "vagas"})`);
      option.value = hub.identifier;
      returnSelect.append(option);
    });
    if (eligibleHubs.some((hub) => hub.identifier === previousSelection)) {
      returnSelect.value = previousSelection;
    }
    returnSelect.disabled = returnBusy;
    returnBtn.disabled = returnBusy;
  } else {
    const option = make("option", "", "Sem hubs com vagas");
    option.value = "";
    returnSelect.append(option);
    returnSelect.disabled = true;
    returnBtn.disabled = true;
  }
}

function renderReturnSummary() {
  const panel = $("return-summary-panel");
  const details = $("return-summary-details");
  const actions = $("return-summary-actions");
  if (!returnSummary) {
    panel.hidden = true;
    details.replaceChildren();
    actions.replaceChildren();
    return;
  }
  panel.hidden = false;
  details.replaceChildren(
    make("p", "", `Distância percorrida: ${formatKm(returnSummary.distanceKm)} · Tarifa: ${formatRate(returnSummary.pricePerKm)}`),
    make("p", "", `Taxa de atraso: ${formatEur(returnSummary.lateFeeAmount)} · Taxa de reserva aplicada: ${formatEur(returnSummary.reservationFeeApplied)}`),
    make("p", "", `Custo total: ${formatEur(returnSummary.totalCost)}`),
    make("p", "", `Valor cobrado: ${formatEur(returnSummary.chargedAmount)} · Valor reembolsado: ${formatEur(returnSummary.refundedAmount)}`),
    make("p", "", `Caução: ${returnSummary.depositStatus || "NONE"} · Pagamento: ${returnSummary.paymentStatus || "SUCCEEDED"}`),
  );
  if (retryMessage) {
    details.append(make("p", retryError ? "msg error" : "msg ok", retryMessage));
  }
  actions.replaceChildren();
  if (returnSummary.paymentStatus === "FAILED") {
    const retryBtn = make("button", "", "Tentar pagamento novamente");
    retryBtn.type = "button";
    retryBtn.id = "retry-payment-btn";
    retryBtn.disabled = retryBusy;
    retryBtn.addEventListener("click", retryPayment);
    actions.append(retryBtn);
  }
}

function batteryLevel(ride) {
  const percent = ride?.batteryPercent;
  if (!ride?.bicycleFleetId || ride.batteryStatus !== "FRESH"
      || !Number.isFinite(percent) || percent < 0 || percent > 100) return null;
  // A API classifica antes de truncar a carga. Só calcular para versões anteriores.
  if (ride.batteryAlert !== undefined) {
    return ["NORMAL", "LOW", "CRITICAL"].includes(ride.batteryAlert) ? ride.batteryAlert : null;
  }
  if (percent <= CRITICAL_BATTERY_PERCENT) return "CRITICAL";
  return percent <= LOW_BATTERY_PERCENT ? "LOW" : "NORMAL";
}

function isCriticalBattery(ride) {
  const percent = ride?.batteryPercent;
  return percent != null && Number.isFinite(Number(percent)) && Number(percent) <= CRITICAL_BATTERY_PERCENT;
}

function renderRideLock() {
  const controls = $("ride-lock-controls");
  const badge = $("ride-lock-badge");
  const lockBtn = $("lock-ride-btn");
  const unlockBtn = $("unlock-ride-btn");
  const lockStatus = $("ride-lock-status");

  if (!rideKnown || !activeRide || !activeRide.bicycleFleetId) {
    controls.hidden = true;
    if (!activeRide || !activeRide.bicycleFleetId) {
      lockMessage = "";
      lockTone = "";
      $("fault-report-section").hidden = true;
    }
    lockStatus.textContent = "";
    lockStatus.className = "msg";
    return;
  }

  const lockState = activeRide.lockState;
  const isLocked = lockState === "LOCKED";
  const criticalBattery = isCriticalBattery(activeRide);

  controls.hidden = false;
  if (isLocked) {
    badge.textContent = "Bloqueada temporariamente";
    badge.className = "badge warn";
  } else if (lockState === "UNKNOWN") {
    badge.textContent = "Estado de bloqueio desconhecido";
    badge.className = "badge";
  } else {
    badge.textContent = "Desbloqueada";
    badge.className = "badge ok";
  }

  lockBtn.hidden = isLocked;
  lockBtn.disabled = lockBusy || isLocked;
  unlockBtn.hidden = !isLocked;
  unlockBtn.disabled = lockBusy || !isLocked || criticalBattery;

  const slo06Message = isLocked && criticalBattery
    ? "Desbloqueio bloqueado por segurança (SLO-06): bateria igual ou inferior a 5%."
    : "";
  const statusText = lockTone === "error" ? lockMessage : (slo06Message || lockMessage);
  const statusTone = lockTone === "error" ? "error" : (slo06Message ? "warn" : lockTone);
  lockStatus.textContent = statusText;
  lockStatus.className = statusTone ? `msg ${statusTone}` : "msg";
}

function renderRide() {
  if (!courier) return;
  const status = $("ride-status");
  status.replaceChildren();
  if (!rideKnown) status.append(make("p", "", "Não foi possível confirmar a utilização ativa. Atualiza para tentar novamente."));
  else if (activeRide) {
    status.append(make("p", "", activeRide.bicycleFleetId
      ? `Utilização ativa · Bicicleta ${activeRide.bicycleFleetId}`
      : "Utilização ativa · Sem bicicleta associada neste momento."));
    if (activeRide.bicycleFleetId) {
      if (activeRide.batteryStatus === "FRESH" && Number.isFinite(activeRide.batteryPercent)) {
        status.append(make("p", "", `Bateria: ${activeRide.batteryPercent}%.`));
      } else if (activeRide.batteryStatus === "STALE" && Number.isFinite(activeRide.batteryPercent)) {
        status.append(make("p", "", `Bateria: ${activeRide.batteryPercent}% (leitura desatualizada).`));
      } else {
        status.append(make("p", "", "Bateria: leitura indisponível."));
      }
    }
    status.append(make("p", "", `Distância percorrida: ${formatKm(activeRide.distanceKm)} · Custo estimado: ${formatEur(activeRide.estimatedCost)}`));
    if (Number.isFinite(activeRide.pricePerKm)) status.append(make("p", "", `Preço: ${formatRate(activeRide.pricePerKm)}`));
    const depositStatus = activeRide.depositStatus || "NONE";
    status.append(make("p", "", depositStatus !== "NONE" && Number.isFinite(activeRide.depositAmount)
      ? `Caução: ${formatEur(activeRide.depositAmount)} (${depositStatus})`
      : `Caução: ${depositStatus}`));
  } else status.append(make("p", "", "Não tens uma utilização ativa."));
  renderRideLock();
  renderReturnControls();
  const returnStatusEl = $("ride-return-status");
  returnStatusEl.replaceChildren();
  if (returnMessage) returnStatusEl.append(make("p", returnError ? "msg error" : "msg", returnMessage));
  const alert = $("low-battery-alert");
  const level = rideKnown ? batteryLevel(activeRide) : null;
  const text = batteryMessages[level] ?? "";
  alert.classList.toggle("error", level === "CRITICAL");
  alert.classList.toggle("warn", level === "LOW");
  // Evitar que a região aria-live repita o mesmo aviso em cada atualização.
  if (alert.textContent !== text) alert.textContent = text;
  const message = $("pickup-status");
  message.replaceChildren();
  if (pickupMessage) message.append(make("p", pickupError ? "msg error" : "msg", pickupMessage));
  renderReservation();
}

async function loadPricing() {
  const current = ++pricingRequestId;
  pricingLoading = true;
  let result = null;
  try {
    result = await Mober.api.pricing();
  } catch {
    // Sem resposta, os valores são desconhecidos: não se aceita reserva nem levantamento direto
  }
  if (current !== pricingRequestId) return;
  pricingLoading = false;
  pricing = Number.isFinite(result?.pricePerKm) && Number.isFinite(result?.depositAmount) ? result : null;
  renderReservation();
}

// Tudo o que um levantamento, uma devolução, uma recusa ou a expiração da reserva podem ter mudado
async function reloadAll() {
  await Promise.all([loadRide(), loadReservation(), loadPricing(), load()]);
}

async function loadRide() {
  const current = ++rideRequestId;
  try {
    const result = await Mober.api.activeRide();
    if (current !== rideRequestId) return;
    activeRide = result;
    rideKnown = true;
    // O aviso não depende do tempo de resposta da pesquisa de postos.
    renderRide();
    void activateReplacementForLowBattery(result);
  } catch {
    if (current !== rideRequestId) return;
    rideKnown = false;
  }
  renderRide();
}

function savePickup(value) {
  if (value) window.localStorage.setItem(pickupStorageKey, JSON.stringify(value));
  else window.localStorage.removeItem(pickupStorageKey);
  pickup = value;
}

function saveReturn(value) {
  if (value) window.localStorage.setItem(returnStorageKey, JSON.stringify(value));
  else window.localStorage.removeItem(returnStorageKey);
}

function schedulePickupCheck() {
  window.clearTimeout(pickupTimer);
  if (pickup) pickupTimer = window.setTimeout(checkPickup, 5000);
}

async function applyPickupResult(result) {
  if (!pickup || result?.requestId !== pickup.requestId || !["PENDING", "STARTED", "REJECTED", "MANUAL_REVIEW"].includes(result.outcome)) {
    throw new Error("Não foi possível confirmar o estado do levantamento.");
  }
  if (result.outcome === "MANUAL_REVIEW") {
    pickupMessage = `O levantamento da bicicleta ${pickup.bicycleFleetId} precisa de verificação no posto. Contacta o operador com a referência ${pickup.requestId}.`;
    pickupError = true;
    return;
  }
  if (result.outcome === "PENDING") {
    pickupMessage = "Levantamento pendente. Estamos a confirmar o desbloqueio.";
    pickupError = false;
    return;
  }
  savePickup(null);
  pickupError = result.outcome === "REJECTED";
  pickupMessage = pickupError ? "O levantamento foi recusado. Escolhe outra bicicleta ou tenta mais tarde." : "Levantamento concluído. Boa viagem!";
  await reloadAll();
}

async function checkPickup() {
  if (!pickup || pickupBusy) return;
  pickupBusy = true;
  renderRide();
  try {
    let result;
    try {
      result = await Mober.api.pickupStatus(pickup.requestId);
    } catch (error) {
      // O primeiro POST pode não ter chegado ao servidor; repete a mesma referência.
      if (error.status !== 404) throw error;
      try {
        // Repete com os valores guardados, que foram os aceites, e não com os atuais
        result = await Mober.api.startPickup(pickup.requestId, pickup.bicycleFleetId, pickup);
      } catch (retryError) {
        if ([400, 403, 404, 409].includes(retryError.status)) {
          savePickup(null);
          pickupError = true;
          pickupMessage = retryError.message || "Não foi possível iniciar o levantamento.";
          await reloadAll();
          return;
        }
        throw retryError;
      }
    }
    await applyPickupResult(result);
  } catch (error) {
    pickupError = true;
    pickupMessage = "Não foi possível confirmar o levantamento. Vamos tentar novamente; não inicies outro pedido.";
  } finally {
    pickupBusy = false;
    renderRide();
    schedulePickupCheck();
  }
}

function newPickupRequestId() {
  const crypto = window.crypto;
  if (typeof crypto.randomUUID === "function") return crypto.randomUUID();

  // getRandomValues também está disponível em HTTP e mantém a aleatoriedade criptográfica.
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join("");
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join("-");
}

async function startPickup(bicycleFleetId) {
  const terms = shownTerms();
  if (!rideKnown || !pickupStorageAvailable || activeRide || pickup || pickupBusy || !reservationKnown || !terms) return;
  try {
    const existing = window.localStorage.getItem(pickupStorageKey);
    if (existing !== null) {
      const saved = JSON.parse(existing);
      if (!saved || typeof saved.requestId !== "string" || typeof saved.bicycleFleetId !== "string") throw new Error("Referência inválida.");
      pickup = saved;
      pickupMessage = "Já existe um levantamento pendente neste navegador.";
      renderRide();
      await checkPickup();
      return;
    }
    const requestId = newPickupRequestId();
    savePickup({ requestId, bicycleFleetId, ...acceptedTerms(terms) });
  } catch {
    pickupError = true;
    pickupMessage = "Não foi possível guardar a referência do levantamento. Verifica as definições do navegador.";
    renderRide();
    return;
  }
  pickupBusy = true;
  pickupError = false;
  pickupMessage = "A iniciar o levantamento…";
  renderRide();
  try {
    await applyPickupResult(await Mober.api.startPickup(pickup.requestId, bicycleFleetId, pickup));
  } catch (error) {
    // As respostas 4xx são definitivas. Em falhas de rede ou 5xx o resultado pode ser desconhecido.
    if ([400, 403, 404, 409].includes(error.status)) {
      savePickup(null);
      pickupMessage = error.message || "Não foi possível iniciar o levantamento.";
      pickupError = true;
      await reloadAll();
    } else {
      pickupMessage = "Não foi possível confirmar o levantamento. Vamos tentar novamente; não inicies outro pedido.";
      pickupError = true;
    }
  } finally {
    pickupBusy = false;
    renderRide();
    schedulePickupCheck();
  }
}

function scheduleExpirationCheck(reservation) {
  window.clearTimeout(expirationTimer);
  const delay = Date.parse(reservation.expiresAt) - Date.now();
  if (Number.isFinite(delay) && delay > 0) {
    expirationTimer = window.setTimeout(async () => {
      await reloadAll();
      // A libertação física pode ocorrer depois do prazo, até à próxima execução periódica.
      window.setTimeout(load, 16000);
      window.setTimeout(load, 61000);
    }, Math.min(delay + 1000, 2147483647));
  }
}

async function loadReservation() {
  const current = ++reservationRequestId;
  try {
    const result = await Mober.api.activeReservation();
    if (current !== reservationRequestId) return;
    activeReservation = result;
    reservationKnown = true;
    if (reservationError || !result) reservationMessage = "";
    reservationError = false;
    if (result) scheduleExpirationCheck(result);
    else window.clearTimeout(expirationTimer);
  } catch (error) {
    if (current !== reservationRequestId) return;
    reservationKnown = false;
    reservationMessage = error.message || "Não foi possível consultar a reserva.";
    reservationError = true;
  }
  renderReservation();
}

async function reserve(fleetId) {
  if (reservationPending || !reservationKnown || activeReservation || !pricing) return;
  const accepted = acceptedTerms(pricing);
  reservationPending = true;
  reservationMessage = "A reservar bicicleta…";
  reservationError = false;
  renderReservation();
  let refused = false;
  try {
    const result = await Mober.api.reserve(fleetId, accepted);
    ++reservationRequestId;
    activeReservation = result;
    reservationKnown = true;
    reservationMessage = "Reserva confirmada.";
    scheduleExpirationCheck(result);
  } catch (error) {
    refused = true;
    const message = error.code === "ACTIVE_RESERVATION_EXISTS"
      ? "Já tens uma reserva ativa."
      : error.code === "BICYCLE_NOT_ELIGIBLE"
        ? "Esta bicicleta deixou de estar disponível. Escolhe outra."
        : error.message || "Não foi possível reservar a bicicleta.";
    // Mesmo após erro de rede, a reserva pode ter sido criada no servidor.
    await reloadAll();
    reservationMessage = message;
    reservationError = true;
  } finally {
    reservationPending = false;
    renderReservation();
    // Depois de uma recusa, os postos já foram recarregados
    if (!refused) await load();
  }
}

async function load() {
  const current = ++requestId;
  hubs = [];
  loaded = false;
  render();
  notice("A carregar os postos…");
  try {
    const data = await Mober.api.availability(availabilityUrl(location, replacements));
    if (current !== requestId) return;
    if (!Array.isArray(data))
      throw new Error("A resposta dos postos é inválida.");
    hubs = data;
    loaded = true;
    notice(
      hubs.length
        ? "Disponibilidade obtida a partir da aplicação."
        : replacements ? "Não foram encontradas bicicletas elegíveis para troca." : "Não foram encontrados postos.",
    );
    render();
  } catch (error) {
    if (current === requestId)
      notice(error.message || "Não foi possível contactar a aplicação.", true);
  }
}

async function setReplacementMode(enabled) {
  if (enabled) returnMode = false;
  replacements = enabled;
  selectedId = null;
  $("replacement-mode").setAttribute("aria-pressed", String(enabled));
  $("replacement-mode").textContent = enabled ? "Voltar a todos os postos" : "Encontrar bicicleta para troca";
  await load();
}

async function activateReplacementForLowBattery(ride) {
  const key = ride?.bicycleFleetId ? `${ride.id ?? ""}:${ride.bicycleFleetId}` : null;
  if (key !== lowBatteryRideKey) {
    lowBatteryRideKey = key;
    lowBatteryHandled = false;
  }
  const level = batteryLevel(ride);
  if (!level) return;
  if (level === "NORMAL") {
    lowBatteryHandled = false;
    return;
  }
  if (lowBatteryHandled) return;
  lowBatteryHandled = true;
  if (!replacements) await setReplacementMode(true);
}

function setFaultStatus(text, tone = "") {
  const status = $("fault-report-status");
  status.textContent = text;
  status.className = tone ? `msg ${tone}` : "msg";
}

async function updateRideLock(lock) {
  if (lockBusy || !rideKnown || !activeRide || !activeRide.bicycleFleetId) return;
  if (!lock && isCriticalBattery(activeRide)) return;
  lockBusy = true;
  lockTone = "";
  lockMessage = lock ? "A bloquear bicicleta temporariamente…" : "A desbloquear bicicleta…";
  setFaultStatus("");
  renderRide();
  try {
    const result = lock ? await Mober.api.lockActiveRide() : await Mober.api.unlockActiveRide();
    ++rideRequestId;
    if (activeRide) {
      activeRide = {
        ...activeRide,
        lockState: result?.lockState ?? (lock ? "LOCKED" : "UNLOCKED"),
      };
    }
    $("fault-report-section").hidden = true;
    lockTone = "ok";
    lockMessage = lock ? "Bicicleta bloqueada temporariamente." : "Bicicleta desbloqueada.";
  } catch (error) {
    lockTone = "error";
    if (!lock && error?.code === "VEHICLE_FAULT") {
      lockMessage = error.message || "Não foi possível desbloquear a bicicleta devido a uma avaria. Reporta a avaria.";
      $("fault-report-section").hidden = false;
      setFaultStatus("");
      $("fault-report-description").focus();
    } else {
      lockMessage = error?.message || (lock ? "Não foi possível bloquear a bicicleta." : "Não foi possível desbloquear a bicicleta.");
    }
  } finally {
    lockBusy = false;
    renderRide();
  }
}

async function submitFaultReport(event) {
  event.preventDefault();
  if (faultBusy) return;
  const description = $("fault-report-description").value.trim();
  if (!description) {
    setFaultStatus("Indica a descrição da avaria.", "error");
    $("fault-report-description").focus();
    return;
  }
  faultBusy = true;
  $("fault-report-submit").disabled = true;
  setFaultStatus("A reportar avaria…");
  try {
    await Mober.api.reportFault(description, location?.latitude ?? null, location?.longitude ?? null);
    $("fault-report-form").reset();
    $("fault-report-section").hidden = true;
    setFaultStatus("Avaria reportada. A tua utilização foi terminada.", "ok");
    await Promise.all([loadRide(), loadReservation(), load()]);
  } catch (error) {
    setFaultStatus(error?.message || "Não foi possível reportar a avaria.", "error");
  } finally {
    faultBusy = false;
    $("fault-report-submit").disabled = false;
  }
}

$("lock-ride-btn").addEventListener("click", () => updateRideLock(true));
$("unlock-ride-btn").addEventListener("click", () => updateRideLock(false));
$("fault-report-form").addEventListener("submit", submitFaultReport);

async function returnBike(hubId) {
  if (!courier || !activeRide || !hubId || returnBusy) return;
  let idempotencyKey;
  try {
    // Reutiliza a chave da viagem ativa: após falha de rede a devolução pode já ter sido registada.
    const existing = window.localStorage.getItem(returnStorageKey);
    const saved = existing === null ? null : JSON.parse(existing);
    if (saved !== null && typeof saved?.idempotencyKey !== "string") throw new Error("Referência inválida.");
    if (saved && saved.rideId === activeRide.id) {
      idempotencyKey = saved.idempotencyKey;
    } else {
      idempotencyKey = newPickupRequestId();
      saveReturn({ rideId: activeRide.id, idempotencyKey });
    }
  } catch {
    returnError = true;
    returnMessage = "Não foi possível guardar a referência da devolução. Verifica as definições do navegador.";
    renderRide();
    if (selectedId != null) showDetails();
    return;
  }
  returnBusy = true;
  returnError = false;
  returnMessage = "A registar a devolução…";
  renderRide();
  if (selectedId != null) showDetails();
  try {
    const summary = await Mober.api.returnRide(hubId, idempotencyKey);
    saveReturn(null);
    returnSummary = summary;
    retryPaymentKey = null;
    returnMessage = "";
    retryMessage = "";
    retryError = false;
    returnMode = false;
    renderReturnSummary();
    await reloadAll();
  } catch (error) {
    // As respostas 4xx são definitivas. Em falhas de rede ou 5xx a chave é mantida para repetir.
    if ([400, 403, 404, 409].includes(error.status)) saveReturn(null);
    returnError = true;
    returnMessage = error.message || "Não foi possível concluir a devolução.";
  } finally {
    returnBusy = false;
    renderRide();
    if (selectedId != null) showDetails();
  }
}

async function retryPayment() {
  if (!courier || !returnSummary || returnSummary.paymentStatus !== "FAILED" || retryBusy) return;
  retryBusy = true;
  retryError = false;
  retryMessage = "A repetir o pagamento…";
  renderReturnSummary();
  try {
    // Mantém a mesma chave até haver resposta: o pagamento pode ter sido concluído sem resposta.
    retryPaymentKey ??= newPickupRequestId();
    const summary = await Mober.api.retryRidePayment(retryPaymentKey);
    retryPaymentKey = null;
    returnSummary = summary;
    retryError = summary.paymentStatus === "FAILED";
    retryMessage = summary.paymentStatus === "FAILED"
      ? "O pagamento voltou a falhar. Tenta novamente."
      : "Pagamento concluído com sucesso.";
  } catch (error) {
    if ([400, 403, 404, 409].includes(error.status)) retryPaymentKey = null;
    retryError = true;
    retryMessage = error.message || "Não foi possível repetir o pagamento.";
  } finally {
    retryBusy = false;
    renderReturnSummary();
  }
}

$("return-ride-btn").addEventListener("click", () => {
  void returnBike($("return-hub-select").value);
});

$("replacement-mode").addEventListener("click", async () => {
  await setReplacementMode(!replacements);
});

$("return-mode").addEventListener("click", async () => {
  returnMode = !returnMode;
  selectedId = null;
  if (returnMode && replacements) {
    await setReplacementMode(false);
  } else {
    render();
  }
});

$("refresh").addEventListener("click", async () => {
  await (courier ? Promise.all([reloadAll(), checkPickup()]) : load());
});

$("location").addEventListener("click", async () => {
  $("location").disabled = true;
  $("location-status").textContent = "A obter localização…";
  try {
    const result = await requestLocation(navigator.geolocation);
    location = result.coords;
    showAll = false;
    const messages = {
      denied:
        "Localização recusada. Os postos são apresentados sem ordenação por distância.",
      timeout:
        "O pedido de localização demorou demasiado. Podes tentar novamente.",
      unavailable:
        "Localização indisponível. Os postos são apresentados sem ordenação por distância.",
      unsupported: "Este navegador não disponibiliza a localização.",
    };
    $("location-status").textContent = location
      ? "Ordenado pela tua localização"
      : messages[result.reason];
    await load();
  } finally {
    $("location").disabled = false;
  }
});

$("radius").addEventListener("change", (event) => {
  const input = event.currentTarget;
  const value = Number(input.value);
  if (!input.value || !Number.isFinite(value) || value < 0.1 || value > 1000) {
    input.value = String(radiusKm);
    $("radius-status").textContent = "Indica um raio entre 0,1 e 1000 km.";
    return;
  }
  radiusKm = value;
  showAll = false;
  selectedId = null;
  render();
});

$("show-all").addEventListener("click", () => {
  showAll = !showAll;
  selectedId = null;
  render();
});

// A sessão é a mesma das restantes páginas (js/api.js); sem ela, requireLogin vai para o login
Mober.renderNav("map.html");
const session = Mober.requireLogin();
if (session) {
  courier = session.user.role === "COURIER";
  $("replacement-mode").hidden = !courier;
  $("reservation-panel").hidden = !courier;
  $("ride-panel").hidden = !courier;
  initializeMap();
  await load();
  if (courier) {
    pickupStorageKey = `mober-pickup-${session.user.id}`;
    returnStorageKey = `mober-return-${session.user.id}`;
    try {
      if (session.user.id == null) throw new Error("Utilizador sem identificador.");
      const raw = window.localStorage.getItem(pickupStorageKey);
      if (raw !== null) {
        const saved = JSON.parse(raw);
        if (!saved || typeof saved.requestId !== "string" || typeof saved.bicycleFleetId !== "string") {
          throw new Error("Referência de levantamento inválida.");
        }
        pickup = saved;
      }
    } catch {
      pickupStorageAvailable = false;
      pickupMessage = "Não foi possível recuperar o estado do levantamento neste navegador.";
      pickupError = true;
      rideKnown = false;
    }
    // Sem await: os postos, a reserva e um levantamento pendente não dependem das tarifas
    void loadPricing();
    await Promise.all([loadReservation(), loadRide()]);
    if (pickup) await checkPickup();
    window.setInterval(loadRide, 10000);
  }
}
