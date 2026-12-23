'use strict';

// The page never sees a token. Every API call goes to the gateway with the session cookie, and the gateway adds the
// user's access token. Calls that change something echo the XSRF-TOKEN cookie in a header, the gateway's CSRF check.

const $ = (id) => document.getElementById(id);

function csrfToken() {
  const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]*)/);
  return match ? decodeURIComponent(match[1]) : '';
}

async function api(method, path, body) {
  const headers = { Accept: 'application/json' };
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (method !== 'GET') headers['X-XSRF-TOKEN'] = csrfToken();
  const response = await fetch(path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
  if (response.status === 401) {
    location.reload(); // the session has expired: start again, signed out
    throw new Error('Your session has expired.');
  }
  const data = await response.json().catch(() => null);
  if (!response.ok) {
    throw new Error(data?.detail ?? `Request failed: ${response.status} ${response.statusText}`);
  }
  return data;
}

function show(text, isError = false) {
  $('message').textContent = text;
  $('message').className = isError ? 'error' : '';
}

const money = (amount) => Number(amount).toFixed(2);
const shortId = (id) => id.slice(-8);
const time = (instant) => new Date(instant).toLocaleTimeString();

/** Replaces a table's rows. Text always goes in as text, never as HTML, so data can't inject markup. */
function fill(tbody, rows, numericColumns = []) {
  tbody.replaceChildren(...rows.map((cells) => {
    const tr = document.createElement('tr');
    cells.forEach((cell, column) => {
      const td = document.createElement('td');
      if (numericColumns.includes(column)) td.className = 'num';
      td.append(cell instanceof Node ? cell : String(cell ?? ''));
      tr.append(td);
    });
    return tr;
  }));
}

function badge(status) {
  const span = document.createElement('span');
  span.className = `badge ${status.toLowerCase()}`;
  span.textContent = status;
  return span;
}

function numberInput(value, min, max, sku) {
  const input = document.createElement('input');
  Object.assign(input, { type: 'number', value, min, max });
  input.dataset.sku = sku;
  return input;
}

/** Orders change from PENDING to a decision in the background, so the page polls while any are still pending. */
const poll = { timer: undefined, pending: new Set() };

async function watchOrders(loadOrders, loadProducts) {
  clearTimeout(poll.timer);
  const orders = await loadOrders();
  const decided = orders.filter((order) => poll.pending.has(order.id) && order.status !== 'PENDING');
  for (const order of decided) {
    show(`Order ${shortId(order.id)} is ${order.status}${order.rejectionReason ? `: ${order.rejectionReason}` : '.'}`,
      order.status === 'REJECTED');
  }
  if (decided.length > 0) await loadProducts(); // a decision changed the stock
  poll.pending = new Set(orders.filter((order) => order.status === 'PENDING').map((order) => order.id));
  if (poll.pending.size > 0) {
    poll.timer = setTimeout(() => watchOrders(loadOrders, loadProducts).catch((error) => show(error.message, true)), 1000);
  }
}

// Customers: products, the order form, and their own orders.

async function loadProducts() {
  const products = await api('GET', '/api/products');
  fill($('products'), products.map((p) => [p.sku, p.name, money(p.price), p.available, numberInput(0, 0, 100, p.sku)]), [2, 3, 4]);
}

async function loadMyOrders() {
  const orders = await api('GET', '/api/orders');
  fill($('orders'), orders.map((o) => [time(o.createdAt), shortId(o.id), money(o.total), badge(o.status), o.rejectionReason]), [2]);
  return orders;
}

async function placeOrder(event) {
  event.preventDefault();
  const lines = [...$('products').querySelectorAll('input')]
    .filter((input) => Number(input.value) > 0)
    .map((input) => ({ sku: input.dataset.sku, quantity: Number(input.value) }));
  if (lines.length === 0) {
    show('Choose a quantity for at least one product.', true);
    return;
  }
  try {
    const order = await api('POST', '/api/orders', { lines });
    show(`Order ${shortId(order.id)} is ${order.status}: inventory decides in a moment.`);
    $('products').querySelectorAll('input').forEach((input) => { input.value = 0; });
    await watchOrders(loadMyOrders, loadProducts);
  } catch (error) {
    show(error.message, true);
  }
}

// Admins: stock levels with adjustments, and everyone's orders.

async function loadStock() {
  const products = await api('GET', '/api/products');
  fill($('stock'), products.map((p) => [p.sku, p.name, p.available, stockAdjuster(p.sku)]), [2, 3]);
}

function stockAdjuster(sku) {
  const delta = numberInput(10, -1000, 1000, sku);
  const button = document.createElement('button');
  button.textContent = 'Apply';
  button.addEventListener('click', async () => {
    try {
      const product = await api('POST', `/api/admin/products/${encodeURIComponent(sku)}/stock-adjustments`, { delta: Number(delta.value) });
      show(`${product.sku} now has ${product.available} in stock.`);
      await loadStock();
    } catch (error) {
      show(error.message, true);
    }
  });
  const cell = document.createElement('span');
  cell.append(delta, ' ', button);
  return cell;
}

async function loadAllOrders() {
  const orders = await api('GET', '/api/admin/orders');
  fill($('all-orders'), orders.map((o) => [time(o.createdAt), shortId(o.id), shortId(o.customerId), money(o.total),
    badge(o.status), o.rejectionReason]), [3]);
  return orders;
}

// Start: ask the gateway who is signed in, then show the matching sections.

async function start() {
  $('logout').addEventListener('submit', () => { $('logout').elements._csrf.value = csrfToken(); });
  $('order-form').addEventListener('submit', placeOrder);

  const me = await api('GET', '/bff/me');
  if (!me.authenticated) {
    $('signed-out').hidden = false;
    return;
  }
  $('who').textContent = `${me.name || me.username} (${me.roles.join(', ')})`;
  $('account').hidden = false;
  if (me.roles.includes('customer')) {
    $('customer').hidden = false;
    await loadProducts();
    await watchOrders(loadMyOrders, loadProducts);
  }
  if (me.roles.includes('admin')) {
    $('admin').hidden = false;
    await loadStock();
    await watchOrders(loadAllOrders, loadStock);
  }
}

start().catch((error) => show(error.message, true));
