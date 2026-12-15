/*
 * Tarifas (US-ADM-04), só para administradores.
 * O que é escrito segue como texto, só com a vírgula trocada por ponto: convertê-lo em número faria
 * "1.000" passar a 1. Todos os limites são validados pelo servidor.
 */
export {}; // é um módulo, mesmo sem exportar nada: os testes importam-no

const { api, showMsg } = Mober;
const $ = (id) => document.getElementById(id);

const deposit = $("deposit-amount");
const price = $("price-per-km");
const saveButton = $("pricing-save");

const decimals = (value, places) => Number(value).toFixed(places).replace(".", ",");
const asTyped = (input) => input.value.trim().replaceAll(",", ".");

/** Mostra os valores do servidor e devolve-os no formato dos campos. */
function renderCurrent({ depositAmount, pricePerKm }) {
  const values = { deposit: decimals(depositAmount, 2), price: decimals(pricePerKm, 3) };
  $("current-deposit").textContent = `${values.deposit} €`;
  $("current-price").textContent = `${values.price} €/km`;
  return values;
}

async function load() {
  try {
    const values = renderCurrent(await api.pricing());
    // Não substitui o que já tenha sido escrito enquanto a resposta não chegava
    deposit.value ||= values.deposit;
    price.value ||= values.price;
  } catch (e) {
    showMsg("pricing-msg", e.message);
  } finally {
    saveButton.disabled = false;
  }
}

async function save(event) {
  event.preventDefault();
  saveButton.disabled = true;
  showMsg("pricing-msg", "");
  try {
    const values = renderCurrent(await api.updatePricing(asTyped(deposit), asTyped(price)));
    deposit.value = values.deposit;
    price.value = values.price;
    showMsg("pricing-msg", "Tarifas guardadas.", true);
  } catch (e) {
    showMsg("pricing-msg", e.message);
  } finally {
    saveButton.disabled = false;
  }
}

Mober.renderNav("admin-pricing.html");
if (Mober.requireRole("ADMIN")) {
  $("pricing-form").addEventListener("submit", save);
  void load();
}
