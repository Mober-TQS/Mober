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

  // Página inicial de cada role depois do login; o operador ainda não tem dashboard (US-OP-01)
  const HOME_PAGES = { COURIER: "map.html", OPERATOR: "profile.html", ADMIN: "admin-users.html" };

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

  /** Redireciona para o login sem sessão e para o perfil se o role não for o pedido. */
  function requireRole(role) {
    const session = requireLogin();
    if (session && session.user.role !== role) {
      location.replace("profile.html");
      return null;
    }
    return session;
  }

  // ---------- API ----------

  async function request(path, options = {}) {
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
      if (body && body.detail) return { message: body.detail, code: body.code };
    } catch (e) {
      // resposta sem JSON: usa a mensagem por omissão
    }
    return { message: ERROR_MESSAGES[response.status] || "Erro " + response.status + " do servidor." };
  }

  const api = {
    status: () => request("/api/status"),
    login: (email, password) =>
      request("/api/auth/login", { method: "POST", body: JSON.stringify({ email, password }) }),
    refresh: () => request("/api/auth/refresh", { method: "POST" }),
    register: (name, email, password) =>
      request("/api/auth/register", { method: "POST", body: JSON.stringify({ name, email, password }) }),
    availability: (path) => request(path),
    activeRide: () => request("/api/rides/me/active"),
    startPickup: (requestId, bicycleFleetId) => request("/api/rides/pickups", {
      method: "POST", body: JSON.stringify({ requestId, bicycleFleetId }),
    }),
    pickupStatus: (requestId) => request("/api/rides/pickups/" + encodeURIComponent(requestId)),
    activeReservation: () => request("/api/reservations/me/active"),
    reserve: (bicycleFleetId) => request("/api/reservations", {
      method: "POST", body: JSON.stringify({ bicycleFleetId }),
    }),
    listBicycles: () => request("/api/bicycles"),
    listHubs: () => request("/api/hubs"),
    listTickets: () => request("/api/tickets"),
    createTicket: (fleetId, type, description) =>
      request("/api/tickets", { method: "POST", body: JSON.stringify({ fleetId, type, description }) }),
    assignTicket: (id, operatorId) =>
      request("/api/tickets/" + id + "/assignee", { method: "PATCH", body: JSON.stringify({ operatorId }) }),
    claimTicket: (id) =>
      request("/api/tickets/" + id + "/claim", { method: "PATCH" }),
    me: () => request("/api/users/me"),
    listUsers: () => request("/api/users"),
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

  /** Desenha a barra de navegação conforme a sessão. `active` é o nome do ficheiro da página atual. */
  function renderNav(active) {
    const session = getSession();
    const links = [
      ["map.html", "Encontrar bicicleta", true],
      ["operator-tickets.html", "Manutenção", true, "OPERATOR"],
      ["profile.html", "A minha conta", true],
      ["admin-tickets.html", "Tickets", true, "ADMIN"],
      ["admin-users.html", "Gestão de contas", true, "ADMIN"],
    ];

    const nav = el("nav");
    links.forEach(([href, label, needsLogin, role]) => {
      if (needsLogin && !session) return;
      if (role && (!session || session.user.role !== role)) return;
      nav.append(el("a", { href, class: href === active ? "active" : "" }, label));
    });

    const who = el("div", { class: "who" });
    if (session) {
      who.append(session.user.name + " · ", roleBadge(session.user.role), el("button", {
        class: "ghost",
        onclick: logout,
      }, "Sair"));
    } else {
      who.append(el("a", { href: "index.html" }, "Entrar"), " · ", el("a", { href: "register.html" }, "Criar conta"));
    }

    const container = document.getElementById("topbar");
    container.textContent = "";
    container.append(el("div", { class: "inner" },
      el("a", { href: "index.html", class: "brand" }, "Möber"),
      nav,
      who));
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
