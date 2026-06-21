"use strict";

const $ = (id) => document.getElementById(id);
const input = $("q");
const list = $("suggestions");
const statusEl = $("status");
const responseEl = $("response");
const responseBody = $("responseBody");
const trendingEl = $("trending");

let items = [];        // current suggestions
let active = -1;       // highlighted index for keyboard nav

// ---- helpers -----------------------------------------------------------

function setStatus(msg, isError) {
  if (!msg) { statusEl.hidden = true; return; }
  statusEl.hidden = false;
  statusEl.textContent = msg;
  statusEl.classList.toggle("error", !!isError);
}

function debounce(fn, ms) {
  let t;
  return (...args) => { clearTimeout(t); t = setTimeout(() => fn(...args), ms); };
}

function escapeHtml(s) {
  return s.replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]));
}

// bold the matched prefix
function highlight(text, prefix) {
  const safe = escapeHtml(text);
  if (prefix && safe.toLowerCase().startsWith(prefix.toLowerCase())) {
    return "<mark>" + safe.slice(0, prefix.length) + "</mark>" + safe.slice(prefix.length);
  }
  return safe;
}

// ---- suggestions -------------------------------------------------------

function renderSuggestions(prefix) {
  if (items.length === 0) { closeList(); return; }
  list.innerHTML = items.map((s, i) =>
    `<li role="option" data-i="${i}" class="${i === active ? "active" : ""}">
       <span class="q">${highlight(s.query, prefix)}</span>
       <span class="score">${s.score.toLocaleString(undefined, { maximumFractionDigits: 1 })}</span>
     </li>`).join("");
  list.hidden = false;
  input.setAttribute("aria-expanded", "true");

  list.querySelectorAll("li").forEach((li) => {
    li.addEventListener("mousedown", (e) => {
      e.preventDefault();
      submit(items[Number(li.dataset.i)].query);
    });
  });
}

function closeList() {
  list.hidden = true;
  list.innerHTML = "";
  active = -1;
  input.setAttribute("aria-expanded", "false");
}

async function doFetch(prefix) {
  if (!prefix) { items = []; closeList(); return; }
  try {
    const res = await fetch(`/suggest?q=${encodeURIComponent(prefix)}`);
    if (!res.ok) throw new Error("HTTP " + res.status);
    items = await res.json();
    active = -1;
    renderSuggestions(prefix);
    setStatus(null);
  } catch (e) {
    setStatus("Could not load suggestions: " + e.message, true);
    closeList();
  }
}

const fetchSuggestions = debounce(doFetch, 150);

// ---- search submission -------------------------------------------------

async function submit(query) {
  const q = (query ?? input.value).trim();
  if (!q) return;
  input.value = q;
  closeList();
  setStatus("Searching…");
  try {
    const res = await fetch("/search", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ query: q }),
    });
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || ("HTTP " + res.status));
    responseEl.hidden = false;
    responseBody.textContent = JSON.stringify(data, null, 2);
    setStatus(null);
    loadTrending();   // reflect the new search
  } catch (e) {
    setStatus("Search failed: " + e.message, true);
  }
}

// ---- trending ----------------------------------------------------------

async function loadTrending() {
  try {
    const res = await fetch("/trending");
    if (!res.ok) throw new Error("HTTP " + res.status);
    const data = await res.json();
    trendingEl.innerHTML = data.length
      ? data.map((s) => `<li data-q="${escapeHtml(s.query)}">${escapeHtml(s.query)}</li>`).join("")
      : `<li class="muted">No trending searches yet — submit a few searches.</li>`;
    trendingEl.querySelectorAll("li[data-q]").forEach((li) =>
      li.addEventListener("click", () => submit(li.dataset.q)));
  } catch (e) {
    trendingEl.innerHTML = `<li class="muted">Could not load trending.</li>`;
  }
}

// ---- keyboard + events -------------------------------------------------

input.addEventListener("input", () => fetchSuggestions(input.value.trim()));

input.addEventListener("keydown", (e) => {
  if (list.hidden) {
    if (e.key === "Enter") submit();
    return;
  }
  if (e.key === "ArrowDown") {
    e.preventDefault();
    active = Math.min(active + 1, items.length - 1);
    renderSuggestions(input.value.trim());
  } else if (e.key === "ArrowUp") {
    e.preventDefault();
    active = Math.max(active - 1, 0);
    renderSuggestions(input.value.trim());
  } else if (e.key === "Enter") {
    e.preventDefault();
    submit(active >= 0 ? items[active].query : input.value);
  } else if (e.key === "Escape") {
    closeList();
  }
});

document.addEventListener("click", (e) => {
  if (!e.target.closest(".combo")) closeList();
});

$("go").addEventListener("click", () => submit());

loadTrending();

// Shareable/demo deep-link: /?q=lon prefills the box and opens suggestions.
const initialQ = new URLSearchParams(location.search).get("q");
if (initialQ) {
  input.value = initialQ;
  input.focus();
  doFetch(initialQ.trim());
}
