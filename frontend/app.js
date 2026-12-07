import { availabilityUrl, requestLocation } from "./location.js";

const $ = (id) => document.getElementById(id);

let token = null;
let location = null;
let hubs = [];
let showAll = false;
let radiusKm = 5;
let loaded = false;
let selectedId = null;
let map;
let markers = [];
let requestId = 0;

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
  if (window.location.protocol === "file:") return;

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
      make("p", "panel-copy", location && !showAll && loaded
        ? `Não há postos num raio de ${radiusKm} km. Podes ver todos os postos.`
        : "Não há postos para apresentar."),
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
  hub.bikes.forEach((bike) =>
    list.append(
      make("li", "", `Bicicleta ${bike.fleetId} · ${bike.battery}% de bateria`),
    ),
  );
  box.append(list);
}

async function load() {
  const current = ++requestId;
  selectedId = null;
  hubs = [];
  loaded = false;
  render();
  if (!token) {
    notice(
      "Inicia sessão para consultar a disponibilidade dos postos.",
    );
    return;
  }
  notice("A carregar os postos…");
  try {
    const response = await fetch(availabilityUrl(location), {
      headers: { Authorization: `Bearer ${token}` },
    });
    if (current !== requestId) return;
    if (response.status === 401) {
      token = null;
      updateSession();
      throw new Error("A sessão expirou. Inicia sessão novamente.");
    }
    if (response.status === 503)
      throw new Error("A disponibilidade está temporariamente indisponível.");
    if (!response.ok)
      throw new Error("Não foi possível carregar os postos. Tenta novamente.");
    const data = await response.json();
    if (current !== requestId) return;
    if (!Array.isArray(data))
      throw new Error("A resposta dos postos é inválida.");
    hubs = data;
    loaded = true;
    notice(
      hubs.length
        ? "Disponibilidade obtida a partir da aplicação."
        : "Não foram encontrados postos.",
    );
    render();
  } catch (error) {
    if (current === requestId)
      notice(error.message || "Não foi possível contactar a aplicação.", true);
  }
}

function updateSession() {
  $("login-form").hidden = !!token;
  $("logout").hidden = !token;
}

$("refresh").addEventListener("click", load);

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

$("login-form").addEventListener("submit", async (event) => {
  event.preventDefault();
  const form = event.currentTarget;
  const data = new FormData(form);
  const button = form.querySelector("button");
  button.disabled = true;
  try {
    const response = await fetch("/api/auth/login", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        email: data.get("email"),
        password: data.get("password"),
      }),
    });
    if (!response.ok)
      throw new Error(
        response.status === 401
          ? "Email ou palavra-passe incorretos."
          : "Não foi possível iniciar sessão.",
      );
    const body = await response.json();
    if (!body.token) throw new Error("Resposta de autenticação inválida.");
    token = body.token;
    form.reset();
    updateSession();
    load();
  } catch (error) {
    notice(error.message || "Não foi possível contactar a aplicação.", true);
  } finally {
    button.disabled = false;
  }
});

$("logout").addEventListener("click", () => {
  token = null;
  updateSession();
  load();
});
initializeMap();
updateSession();
load();
