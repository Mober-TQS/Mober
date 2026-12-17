/*
 * Módulo partilhado por todas as páginas do Möber.
 * Fala com a API REST do backend (mesma origem, por isso não há CORS) e gere a sessão.
 */
const Mober = (() => {
  const SESSION_KEY = "mober-session";

  const ROLE_LABELS = { COURIER: "Estafeta", OPERATOR: "Operador", ADMIN: "Administrador" };
  const ERROR_MESSAGES = {
    400: "Confirma os dados e tenta novamente.",
    401: "Email ou password incorretos.",
    403: "Não tens permissão para fazer isto.",
    404: "Não encontrado.",
    409: "Já existe uma conta com este email.",
    503: "Serviço temporariamente indisponível. Tenta novamente.",
    423: "Esta conta está suspensa. Contacta um administrador.",
  };

  // Página inicial de cada role depois do login: a primeira do menu desse perfil
  const HOME_PAGES = { COURIER: "map.html", OPERATOR: "operator-tickets.html", ADMIN: "admin-users.html" };

  // ---------- Sessão ----------

  function getSession() {
    try {
      return JSON.parse(sessionStorage.getItem(SESSION_KEY));
    } catch (e) {
      return null;
    }
  }

  function saveSession(session) {
    sessionStorage.setItem(SESSION_KEY, JSON.stringify(session));
  }

  function clearSession() {
    sessionStorage.removeItem(SESSION_KEY);
  }

  function homePage(session) {
    return HOME_PAGES[session.user.role] || "profile.html";
  }

  /** Redireciona para o login se não houver sessão. Devolve a sessão atual. */
  function requireLogin() {
    const session = getSession();
    if (!session) {
      location.replace("index.html");
      return null;
    }
    return session;
  }

  /** Redireciona para o login sem sessão e para o perfil se o role não for um dos pedidos. */
  function requireRole(...roles) {
    const session = requireLogin();
    if (session && !roles.includes(session.user.role)) {
      location.replace("profile.html");
      return null;
    }
    return session;
  }

  // ---------- API ----------

  // Quem usa a app não perde a sessão: a menos de 1 h do fim, o token é trocado por um novo antes do pedido
  const RENEW_BEFORE_MS = 60 * 60 * 1000;
  const REFRESH_PATH = "/api/auth/refresh";
  let renewal = null;

  function request(path, options = {}) {
    // Sem renovação, o pedido sai logo, como antes
    if (path.startsWith("/api/auth/") || !expiresSoon()) return send(path, options);
    return renew().then(() => send(path, options));
  }

  function expiresSoon() {
    const session = getSession();
    const expiresAt = session ? Date.parse(session.expiresAt) : NaN;
    return Number.isFinite(expiresAt) && expiresAt - Date.now() <= RENEW_BEFORE_MS;
  }

  async function renew() {
    // Pedidos em paralelo partilham a mesma renovação
    renewal = renewal || send(REFRESH_PATH, { method: "POST" })
      .then(saveSession)
      .finally(() => { renewal = null; });
    try {
      await renewal;
    } catch (e) {
      // Sessão já inválida (401): o send() limpou-a e redirecionou, por isso o pedido também falha.
      // Outro erro (ex.: 503): o token atual ainda serve, segue com ele.
      if (!getSession()) throw e;
    }
  }

  async function send(path, options = {}) {
    const session = getSession();
    const headers = { "Content-Type": "application/json", ...(options.headers || {}) };
    if (session) headers["Authorization"] = "Bearer " + session.token;

    const response = await fetch(path, { ...options, headers });

    // Token expirado ou conta suspensa/apagada: a sessão deixa de ser válida
    if (response.status === 401 && session) {
      clearSession();
      location.replace("index.html?expired=1");
      throw new Error("A sessão expirou. Inicia sessão novamente.");
    }
    if (!response.ok) {
      const { message, code } = await errorDetails(response);
      const error = new Error(message);
      error.code = code;
      error.status = response.status;
      throw error;
    }
    return response.status === 204 ? null : response.json();
  }

  async function errorDetails(response) {
    try {
      const body = await response.json();
      if (body && (body.detail || body.code)) {
        return { message: body.detail || "", code: body.code || "" };
      }
    } catch (e) {
      // resposta sem JSON: usa a mensagem por omissão
    }
    return { message: ERROR_MESSAGES[response.status] || "Erro " + response.status + " do servidor." };
  }

  const api = {
    login: (email, password) =>
      request("/api/auth/login", { method: "POST", body: JSON.stringify({ email, password }) }),
    register: (name, email, password) =>
      request("/api/auth/register", { method: "POST", body: JSON.stringify({ name, email, password }) }),
    availability: (path) => request(path),
    activeRide: () => request("/api/rides/me/active"),
    completedRides: () => request("/api/rides/me"),
    lockActiveRide: () => request("/api/rides/me/lock", { method: "POST" }),
    unlockActiveRide: () => request("/api/rides/me/unlock", { method: "POST" }),
    reportFault: (description, latitude = null, longitude = null) => {
      const body = { description };
      if (Number.isFinite(latitude) && Number.isFinite(longitude)) {
        body.latitude = latitude;
        body.longitude = longitude;
      }
      return request("/api/fault-reports", { method: "POST", body: JSON.stringify(body) });
    },
    returnRide: (hubId, idempotencyKey) => request("/api/rides/me/return", {
      method: "POST",
      headers: idempotencyKey ? { "Idempotency-Key": idempotencyKey } : {},
      body: JSON.stringify({ hubId }),
    }),
    retryRidePayment: (idempotencyKey) => request("/api/rides/me/payment/retry", {
      method: "POST",
      headers: idempotencyKey ? { "Idempotency-Key": idempotencyKey } : {},
    }),
    payments: () => request("/api/payments/me"),
    pricing: () => request("/api/pricing"),
    updatePricing: (depositAmount, pricePerKm) =>
      request("/api/pricing", { method: "PUT", body: JSON.stringify({ depositAmount, pricePerKm }) }),
    // expected*: os valores que o estafeta viu; se já não forem os atuais, o servidor recusa com PRICE_CHANGED
    startPickup: (requestId, bicycleFleetId, { expectedPricePerKm, expectedDepositAmount } = {}) =>
      request("/api/rides/pickups", {
        method: "POST",
        body: JSON.stringify({ requestId, bicycleFleetId, expectedPricePerKm, expectedDepositAmount }),
      }),
    pickupStatus: (requestId) => request("/api/rides/pickups/" + encodeURIComponent(requestId)),
    activeReservation: () => request("/api/reservations/me/active"),
    reserve: (bicycleFleetId, { expectedPricePerKm, expectedDepositAmount } = {}) => request("/api/reservations", {
      method: "POST", body: JSON.stringify({ bicycleFleetId, expectedPricePerKm, expectedDepositAmount }),
    }),
    listBicycles: () => request("/api/bicycles"),
    changeBicycleStatus: (fleetId, status, hubIdentifier) =>
      request("/api/bicycles/" + encodeURIComponent(fleetId) + "/status",
        { method: "PATCH", body: JSON.stringify({ status, hubIdentifier }) }),
    moveBicycle: (fleetId, fromHubIdentifier, toHubIdentifier) =>
      request("/api/bicycles/" + encodeURIComponent(fleetId) + "/hub",
        { method: "PATCH", body: JSON.stringify({ fromHubIdentifier, toHubIdentifier }) }),
    recordBattery: (fleetId, batteryPercent) =>
      request("/api/bicycles/" + encodeURIComponent(fleetId) + "/battery",
        { method: "PATCH", body: JSON.stringify({ batteryPercent }) }),
    listPickupReviews: () => request("/api/pickup-reviews"),
    confirmPickupSecured: (requestId) =>
      request("/api/pickup-reviews/" + encodeURIComponent(requestId) + "/confirm-secured", { method: "POST" }),
    listHubs: () => request("/api/hubs"),
    createHub: (hub) => request("/api/hubs", { method: "POST", body: JSON.stringify(hub) }),
    registerBicycle: (fleetId, hubIdentifier) =>
      request("/api/bicycles", { method: "POST", body: JSON.stringify({ fleetId, hubIdentifier }) }),
    listTickets: () => request("/api/tickets"),
    createTicket: (fleetId, type, description) =>
      request("/api/tickets", { method: "POST", body: JSON.stringify({ fleetId, type, description }) }),
    assignTicket: (id, operatorId) =>
      request("/api/tickets/" + id + "/assignee", { method: "PATCH", body: JSON.stringify({ operatorId }) }),
    claimTicket: (id) =>
      request("/api/tickets/" + id + "/claim", { method: "PATCH" }),
    closeTicket: (id, notes, hubIdentifier, descriptionVersion) =>
      request("/api/tickets/" + id + "/close", { method: "PATCH", body: JSON.stringify({ notes, hubIdentifier, descriptionVersion }) }),
    me: () => request("/api/users/me"),
    listUsers: () => request("/api/users"),
    dashboard: () => request("/api/admin/dashboard"),
    createUser: (name, email, password, role) =>
      request("/api/users", { method: "POST", body: JSON.stringify({ name, email, password, role }) }),
    updateUser: (id, changes) =>
      request("/api/users/" + id, { method: "PATCH", body: JSON.stringify(changes) }),
  };

  // ---------- DOM e formatação ----------

  /** Cria um elemento sem usar innerHTML (evita XSS com dados vindos da base de dados). */
  function el(tag, props = {}, ...children) {
    const node = document.createElement(tag);
    Object.entries(props).forEach(([key, value]) => {
      if (key === "class") node.className = value;
      else if (key.startsWith("on")) node.addEventListener(key.slice(2), value);
      else if (value !== undefined && value !== null) node.setAttribute(key, value);
    });
    children.flat().forEach(child => {
      if (child === null || child === undefined || child === false) return;
      node.append(child instanceof Node ? child : document.createTextNode(String(child)));
    });
    return node;
  }

  function showMsg(target, text, ok = false) {
    const node = typeof target === "string" ? document.getElementById(target) : target;
    node.textContent = text || "";
    node.className = "msg " + (text ? (ok ? "ok" : "error") : "");
  }

  function roleBadge(role) {
    return el("span", { class: "badge role-" + role }, ROLE_LABELS[role] || role);
  }

  function statusBadge(suspended) {
    return suspended
      ? el("span", { class: "badge bad" }, "Suspensa")
      : el("span", { class: "badge ok" }, "Ativa");
  }

  function formatDate(iso) {
    return iso ? new Date(iso).toLocaleString("pt-PT") : "—";
  }

  /** Menu de cada perfil: só as páginas a que esse perfil tem acesso, pela ordem em que aparecem. */
  const MENUS = {
    COURIER: [["map.html", "Mapa"], ["courier-history.html", "Histórico"]],
    OPERATOR: [["operator-tickets.html", "Tickets"], ["fleet.html", "Frota"]],
    ADMIN: [["admin-users.html", "Contas"], ["admin-tickets.html", "Tickets"], ["fleet.html", "Frota"],
      ["admin-dashboard.html", "Painel"], ["admin-pricing.html", "Tarifas"]],
  };

  /**
   * Desenha o cabeçalho comum: logótipo, menu do perfil, utilizador e "Terminar sessão".
   * O nome do utilizador é o link para a página da conta (profile.html).
   * `active` é o nome do ficheiro da página atual, que fica destacada no menu.
   */
  function renderNav(active) {
    const session = getSession();
    const container = document.getElementById("topbar");
    const brand = el("a", { href: session ? homePage(session) : "index.html", class: "brand", "aria-label": "Möber, página inicial" },
      el("img", { src: "img/logo-icon.png", alt: "", width: 49, height: 36 }),
      el("span", { "aria-hidden": "true" }, "möber"));

    const inner = el("div", { class: "inner" }, brand);
    if (session) {
      const items = (MENUS[session.user.role] || []).map(([href, label]) =>
        el("li", {}, el("a", { href, "aria-current": href === active ? "page" : null }, label)));
      inner.append(
        el("nav", { "aria-label": "Menu principal" }, el("ul", {}, items)),
        el("div", { class: "who" },
          el("a", { href: "profile.html", class: "who-name", title: "A tua conta",
            "aria-current": active === "profile.html" ? "page" : null }, session.user.name),
          roleBadge(session.user.role),
          el("button", { type: "button", class: "ghost", onclick: logout }, "Terminar sessão")));
    } else {
      inner.append(el("div", { class: "who" },
        el("a", { href: "index.html", "aria-current": active === "index.html" ? "page" : null }, "Entrar"),
        el("a", { href: "register.html", "aria-current": active === "register.html" ? "page" : null }, "Criar conta")));
    }

    container.replaceChildren(el("a", { href: "#content", class: "skip-link" }, "Saltar para o conteúdo"), inner);
  }

  function logout() {
    clearSession();
    location.href = "index.html";
  }

  return {
    api, getSession, saveSession, clearSession, homePage, requireLogin, requireRole,
    el, showMsg, roleBadge, statusBadge, formatDate, renderNav, logout,
    ROLE_LABELS, ROLE_VALUES: Object.keys(ROLE_LABELS),
  };
})();
