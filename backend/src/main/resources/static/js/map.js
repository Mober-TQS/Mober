import { availabilityUrl, requestLocation } from "./location.js";

const $ = (id) => document.getElementById(id);

let location = null;
let hubs = [];
let showAll = false;
let radiusKm = 5;
let loaded = false;
let selectedId = null;
let map;
let markers = [];
let requestId = 0;
let courier = false;
let replacements = false;
let activeReservation = null;
let reservationKnown = false;
let reservationPending = false;
let reservationRequestId = 0;
let expirationTimer;
let reservationMessage = "";
let reservationError = false;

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
  const visibleHubs = location && !showAll
    ? hubs.filter((hub) => Number.isFinite(hub.distanceKm) && hub.distanceKm <= radiusKm)
    : hubs;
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
      make("p", "panel-copy", !loaded ? "" : location && !showAll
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
      make("span", "station-count", String(hub.availableCount)),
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
        fillColor: hub.availableCount ? "#326c38" : "#829381",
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

  if (selectedId != null) showDetails();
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
  box.append(
    make(
      "p",
      "",
      `${hub.availableCount} ${hub.availableCount === 1 ? "bicicleta disponível" : "bicicletas disponíveis"}`,
    ),
  );
  if (!hub.bikes.length) {
    box.append(
      make("p", "panel-copy", "Não há bicicletas elegíveis neste posto."),
    );
    return;
  }
  const list = make("ul");
  hub.bikes.forEach((bike) => {
    const item = make("li", "bike-row");
    item.append(make("span", "", `Bicicleta ${bike.fleetId} · ${bike.battery}% de bateria`));
    if (courier) {
      const button = make("button", "button dark", "Reservar");
      button.type = "button";
      button.setAttribute("aria-label", `Reservar bicicleta ${bike.fleetId}`);
      button.disabled = !reservationKnown || reservationPending || !!activeReservation;
      button.addEventListener("click", () => reserve(bike.fleetId));
      item.append(button);
    }
    list.append(item);
  });
  box.append(list);
}

function renderReservation() {
  if (!courier) return;
  const status = $("reservation-status");
  status.replaceChildren();
  if (activeReservation) {
    const date = new Date(activeReservation.expiresAt);
    status.append(make("p", "", `Bicicleta ${activeReservation.bicycleFleetId} · ${activeReservation.hub.name}`));
    status.append(make("p", "", `Levanta até ${date.toLocaleString("pt-PT")}.`));
  } else if (!reservationMessage) {
    status.append(make("p", "", reservationKnown ? "Não tens uma reserva ativa." : "A consultar a tua reserva…"));
  }
  if (reservationMessage) status.append(make("p", reservationError ? "error" : "", reservationMessage));
  if (selectedId != null) showDetails();
}

function scheduleExpirationCheck(reservation) {
  window.clearTimeout(expirationTimer);
  const delay = Date.parse(reservation.expiresAt) - Date.now();
  if (Number.isFinite(delay) && delay > 0) {
    expirationTimer = window.setTimeout(async () => {
      await loadReservation();
      await load();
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
  if (reservationPending || !reservationKnown || activeReservation) return;
  reservationPending = true;
  reservationMessage = "A reservar bicicleta…";
  reservationError = false;
  renderReservation();
  try {
    const result = await Mober.api.reserve(fleetId);
    ++reservationRequestId;
    activeReservation = result;
    reservationKnown = true;
    reservationMessage = "Reserva confirmada.";
    scheduleExpirationCheck(result);
  } catch (error) {
    const message = error.code === "ACTIVE_RESERVATION_EXISTS"
      ? "Já tens uma reserva ativa."
      : error.code === "BICYCLE_NOT_ELIGIBLE"
        ? "Esta bicicleta deixou de estar disponível. Escolhe outra."
        : error.message || "Não foi possível reservar a bicicleta.";
    // Mesmo após erro de rede, a reserva pode ter sido criada no servidor.
    await loadReservation();
    reservationMessage = message;
    reservationError = true;
  } finally {
    reservationPending = false;
    renderReservation();
    await load();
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

$("replacement-mode").addEventListener("click", async () => {
  replacements = !replacements;
  selectedId = null;
  $("replacement-mode").setAttribute("aria-pressed", String(replacements));
  $("replacement-mode").textContent = replacements ? "Voltar a todos os postos" : "Encontrar bicicleta para troca";
  await load();
});

$("refresh").addEventListener("click", async () => {
  await Promise.all([load(), ...(courier ? [loadReservation()] : [])]);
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
  initializeMap();
  await load();
  if (courier) await loadReservation();
}
