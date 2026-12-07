// Hi3-Nettools dashboard — vanilla JS, no build step.
// Everything is generated from GET /api/tools so the UI tracks the registry.

const $ = (sel) => document.querySelector(sel);
const CAT_LABELS = {
  discovery: "Discovery",
  mapping: "Mapping",
  diagnostics: "Diagnostics",
  analysis: "Analysis",
  packet: "Packet",
  capture: "Capture",
  mitm: "MITM",
  exploit: "Exploit",
  shell: "Shell",
  system: "System",
};
const DANGER_DOT = { safe: "safe", active: "active-d", offensive: "offensive" };

let TOOLS = [];
let current = null;   // selected tool spec
let ws = null;        // live job socket
let currentJob = null;

// ---- theme -----------------------------------------------------------------
function setTheme(name) {
  document.documentElement.dataset.theme = name;
  try { localStorage.setItem("nt-theme", name); } catch (_) {}
}
document.querySelectorAll("[data-theme-set]").forEach((b) =>
  b.addEventListener("click", () => setTheme(b.dataset.themeSet))
);
const QS = new URLSearchParams(location.search);
setTheme((() => {
  const q = QS.get("theme");
  if (q && ["dark", "light", "stealth"].includes(q)) return q;
  try { return localStorage.getItem("nt-theme") || "dark"; } catch (_) { return "dark"; }
})());

// ---- boot ------------------------------------------------------------------
async function boot() {
  const [tools, engines] = await Promise.all([
    fetch("api/tools").then((r) => r.json()),
    fetch("api/engines").then((r) => r.json()),
  ]);
  TOOLS = tools.tools;
  $("#version").textContent = "v" + tools.version;
  renderEngines(engines);
  renderSidebar();
  // Deep-link: ?tool=<id> opens a module (and its help) on load.
  const wanted = QS.get("tool");
  if (wanted && TOOLS.some((t) => t.id === wanted)) {
    selectTool(wanted);
    if (QS.has("help")) $("#tool-help").open = true;
  }
}

function renderEngines(engines) {
  $("#engines").innerHTML = Object.entries(engines)
    .map(([id, ok]) => `<span class="${ok ? "ok" : "no"}">${id}</span>`)
    .join(" · ");
}

function renderSidebar() {
  const nav = $("#sidebar");
  nav.innerHTML = "";
  const byCat = {};
  TOOLS.forEach((t) => (byCat[t.category] ||= []).push(t));
  Object.keys(byCat).forEach((cat) => {
    const label = document.createElement("div");
    label.className = "cat-label";
    label.textContent = CAT_LABELS[cat] || cat;
    nav.appendChild(label);
    byCat[cat].forEach((t) => {
      const disabled = (t.missing || []).length > 0;
      const el = document.createElement("div");
      el.className = "tool-link" + (disabled ? " disabled" : "");
      el.dataset.tool = t.id;
      el.innerHTML =
        `<span><span class="dot ${DANGER_DOT[t.danger]}"></span> ${t.name}</span>` +
        (disabled ? `<span class="help">needs ${t.missing.join(",")}</span>` : "");
      el.title = disabled ? `Missing engine: ${t.missing.join(", ")}` : t.summary;
      el.addEventListener("click", () => selectTool(t.id));
      nav.appendChild(el);
    });
  });
}

// ---- tool selection + form -------------------------------------------------
function selectTool(id) {
  current = TOOLS.find((t) => t.id === id);
  if (!current) return;
  document.querySelectorAll(".tool-link").forEach((e) =>
    e.classList.toggle("active", e.dataset.tool === id)
  );
  $("#tool-name").textContent = current.name;
  $("#tool-summary").textContent =
    current.summary + (current.needs_root ? "  (needs root)" : "");
  const badge = $("#tool-danger");
  badge.className = "badge " + current.danger;
  badge.textContent = current.danger;
  renderHelp(current);
  renderForm(current);
  $("#console").textContent = "";
  setState("");
}

function renderHelp(tool) {
  const wrap = $("#tool-help");
  const body = $("#tool-help-body");
  const doc = (tool.doc || "").trim();
  if (!doc && !(tool.params || []).length) {
    wrap.hidden = true;
    return;
  }
  wrap.hidden = false;
  // Render the doc as paragraphs; append a parameter reference.
  const paras = doc
    .split(/\n\s*\n/)
    .map((p) => `<p>${p.replace(/\s*\n\s*/g, " ").trim()}</p>`)
    .join("");
  const params = (tool.params || [])
    .map((p) => {
      const meta = [
        p.required ? "required" : "",
        p.choices && p.choices.length ? p.choices.filter(Boolean).join(" | ") : "",
        p.default != null && p.default !== "" ? `default: ${p.default}` : "",
      ].filter(Boolean).join(", ");
      return `<li><code>${p.name}</code>${meta ? ` <span class="pmeta">(${meta})</span>` : ""}` +
             `${p.help ? ` — ${p.help}` : ""}</li>`;
    })
    .join("");
  const engines = (tool.requires || []).length
    ? `<p class="help-engines">Engines: ${tool.requires.join(", ")}` +
      `${tool.needs_root ? " · needs root" : ""}</p>`
    : (tool.needs_root ? `<p class="help-engines">Needs root</p>` : "");
  body.innerHTML = paras + engines + (params ? `<p>Parameters:</p><ul>${params}</ul>` : "");
}

function renderForm(tool) {
  const form = $("#param-form");
  form.innerHTML = "";
  form.hidden = false;
  tool.params.forEach((p) => {
    const field = document.createElement("div");
    field.className = "field" + (p.type === "bool" ? " bool" : "");
    const id = "p_" + p.name;
    let control;
    if (p.type === "bool") {
      control = `<input type="checkbox" id="${id}" ${p.default ? "checked" : ""}/>`;
      field.innerHTML = `${control}<label for="${id}">${p.label}</label>`;
    } else if (p.type === "choice") {
      const opts = p.choices
        .map((c) => `<option ${c === p.default ? "selected" : ""}>${c}</option>`)
        .join("");
      field.innerHTML =
        `<label for="${id}">${p.label}${p.required ? ' <span class="req">*</span>' : ""}</label>` +
        `<select id="${id}">${opts}</select>` +
        (p.help ? `<span class="help">${p.help}</span>` : "");
    } else {
      const type = p.type === "int" ? "number" : "text";
      const val = p.default != null ? `value="${p.default}"` : "";
      field.innerHTML =
        `<label for="${id}">${p.label}${p.required ? ' <span class="req">*</span>' : ""}</label>` +
        `<input type="${type}" id="${id}" ${val} placeholder="${p.placeholder || ""}"/>` +
        (p.help ? `<span class="help">${p.help}</span>` : "");
    }
    form.appendChild(field);
  });
  $("#run-row").hidden = false;
  $("#cancel-btn").hidden = true;
}

function collectParams() {
  const out = {};
  current.params.forEach((p) => {
    const el = document.getElementById("p_" + p.name);
    if (!el) return;
    out[p.name] = p.type === "bool" ? el.checked : el.value;
  });
  return out;
}

// ---- run / stream ----------------------------------------------------------
function setState(text, cls = "") {
  const s = $("#job-state");
  s.textContent = text;
  s.className = "job-state " + cls;
}

function appendLine(text, cls = "") {
  const c = $("#console");
  const span = document.createElement("span");
  if (cls) span.className = cls;
  span.textContent = text + "\n";
  c.appendChild(span);
  c.scrollTop = c.scrollHeight;
}

async function runTool() {
  if (!current) return;
  $("#console").textContent = "";
  const missing = current.missing || [];
  if (missing.length) {
    appendLine(`! missing engine(s): ${missing.join(", ")}`, "l-error");
    return;
  }
  $("#run-btn").disabled = true;
  setState("starting…", "running");
  let res;
  try {
    res = await fetch("api/jobs", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ tool: current.id, params: collectParams() }),
    }).then((r) => r.json());
  } catch (e) {
    appendLine("! could not reach server", "l-error");
    $("#run-btn").disabled = false;
    return;
  }
  if (res.error) {
    appendLine("! " + res.error, "l-error");
    $("#run-btn").disabled = false;
    return;
  }
  currentJob = res.job_id;
  openStream(res.job_id);
}

function openStream(jobId) {
  const proto = location.protocol === "https:" ? "wss" : "ws";
  ws = new WebSocket(`${proto}://${location.host}/ws/jobs/${jobId}`);
  $("#cancel-btn").hidden = false;
  ws.onmessage = (msg) => {
    const ev = JSON.parse(msg.data);
    if (ev.type === "line") appendLine(ev.text, ev.text.startsWith("$") ? "l-cmd" : "");
    else if (ev.type === "error") { appendLine("! " + ev.text, "l-error"); setState("error", "error"); }
    else if (ev.type === "result") { if (ev.text) appendLine("= " + ev.text, "l-result"); }
    else if (ev.type === "status") {
      appendLine("· " + ev.text, "l-status");
      if (ev.text === "running") setState("running", "running");
      if (ev.text === "done" || ev.text === "closed") setState("done", "done");
      if (ev.text === "cancelled") setState("cancelled");
    }
  };
  ws.onclose = () => {
    $("#run-btn").disabled = false;
    $("#cancel-btn").hidden = true;
    if ($("#job-state").textContent === "running") setState("done", "done");
  };
  ws.onerror = () => appendLine("! stream error", "l-error");
}

async function cancelJob() {
  if (!currentJob) return;
  await fetch(`api/jobs/${currentJob}/cancel`, { method: "POST" });
  setState("stopping…");
}

$("#run-btn").addEventListener("click", runTool);
$("#cancel-btn").addEventListener("click", cancelJob);

boot().catch((e) => {
  document.querySelector(".panel").innerHTML =
    `<p style="color:var(--danger)">Failed to load: ${e}</p>`;
});
