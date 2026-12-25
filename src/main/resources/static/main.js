"use strict";
const $ = (s) => document.querySelector(s),
  modal = $("#modal"),
  content = $("#content"),
  main = $("#main");
const money = (n) => "₹" + Number(n).toLocaleString("en-IN"),
  text = (id, v) => ($(id).textContent = v);
const esc = (s) =>
  String(s ?? "").replace(
    /[&<>"']/g,
    (c) =>
      ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[
        c
      ],
  );
const icon = (name) =>
  `<svg aria-hidden="true"><use href="/icons.svg#${name}"/></svg>`;
const fmt = (d, options) =>
  new Intl.DateTimeFormat("en-IN", {
    timeZone: "Asia/Kolkata",
    ...options,
  }).format(new Date(d));
const day = (d) => fmt(d, { weekday: "short", day: "numeric", month: "short" }),
  time = (d) => fmt(d, { hour: "numeric", minute: "2-digit", hour12: true }),
  date = (d) =>
    day(d) + " " + fmt(d, { year: "numeric" }) + " · " + time(d) + " IST";
const art = (e) =>
  ["cricket", "football"].includes(e.poster)
    ? "/img/" + e.poster + ".svg"
    : e.poster.length === 36
      ? "/api/posters/" + encodeURIComponent(e.poster)
      : "/img/" + encodeURIComponent(e.poster) + ".webp";
const cityOf = (e) => e.venue.split(",").pop().trim();
const categories = {
  All: "grid-2x2",
  Music: "music-2",
  Movies: "film",
  Comedy: "mic-vocal",
  Theatre: "drama",
  Workshops: "paintbrush",
  Food: "utensils",
  Sports: "ticket",
};
let cfg = {},
  events = [],
  user = null,
  saved = [],
  notices = [],
  lease = null,
  selected = null,
  show = null,
  seats = [],
  deadline = 0,
  serial = 0,
  heroIndex = 0,
  category = "All",
  city = "",
  sort = "date",
  when = "any",
  budget = Infinity,
  csrf = "",
  toastTimer,
  screen = "",
  busy = false,
  dispose = null,
  route = "",
  polling = false;
function notice(msg) {
  clearTimeout(toastTimer);
  text("#toast", msg);
  $("#toast").hidden = false;
  toastTimer = setTimeout(() => ($("#toast").hidden = true), 4800);
}
function problem(e) {
  if (modal.open) text("#error", e.message);
  else notice(e.message || "Please retry.");
}
function go(where) {
  if (modal.open) modal.close();
  if (location.hash.slice(1) === where) render().catch(problem);
  else location.hash = where;
}
function openPanel(name, title, wide = false) {
  dispose?.();
  dispose = null;
  screen = name;
  modal.classList.toggle("arrive", name === "auth");
  text("#heading", title);
  text("#error", "");
  content.replaceChildren();
  modal.classList.toggle("wide", wide);
  if (!modal.open) modal.showModal();
}
$("#close").onclick = () => modal.close();
modal.onclose = () => {
  if (!modal.open) {
    dispose?.();
    dispose = null;
    screen = "";
    content.replaceChildren();
  }
};
async function api(
  path,
  body,
  method = body === undefined ? "GET" : "POST",
  retry = true,
) {
  const form = body instanceof FormData;
  if (method !== "GET" && !csrf) csrf = (await api("csrf")).token;
  const res = await fetch("/api/" + path, {
    method,
    headers: {
      ...(form ? {} : { "Content-Type": "application/json" }),
      ...(method === "GET" ? {} : { "X-CSRF-Token": csrf }),
    },
    body: form ? body : JSON.stringify(body),
    signal: AbortSignal.timeout(18000),
  });
  if (res.headers.has("X-CSRF-Invalid") && retry) {
    csrf = "";
    return api(path, body, method, false);
  }
  const result = await res.json().catch(() => null);
  if (!res.ok) {
    if (
      res.status === 401 &&
      user &&
      ![
        "login",
        "login/verify",
        "reset",
        "password",
        "mfa/start",
        "mfa/enable",
        "mfa/disable",
      ].includes(path)
    ) {
      user = null;
      saved = [];
      notices = [];
      lease = null;
      profile();
      go("home");
    }
    const e = Error(
      result?.message ||
        {
          401: "Please sign in.",
          403: "Permission denied.",
          413: "File or request too large.",
          429: "Too many attempts. Try again in one minute.",
        }[res.status] ||
        "Request failed. Please try again.",
    );
    e.status = res.status;
    throw e;
  }
  return result;
}
function profile() {
  $("#studio").hidden = user?.role !== "ADMIN";
  $("#tickets").hidden = user?.role === "ADMIN";
  $("#profile").innerHTML = user
    ? icon("user") + `<span>${esc(user.displayName || user.username)}</span>`
    : "Sign in";
  $("#profile").ariaLabel = user ? "My account" : "Sign in";
  $("#city").innerHTML =
    icon("map-pin") + esc(city || "All cities") + icon("chevron-down");
  $("#bell i").hidden = !notices.some((n) => !n.seen);
}
function row(name, label, action, sub = "") {
  return `<button class="item" data-act="${action}">${icon(name)}<span>${esc(label)}<small>${esc(sub)}</small></span>${icon("chevron-right")}</button>`;
}
function account() {
  if (!user) return openAuth();
  openPanel("account", user.displayName || "@" + user.username);
  content.innerHTML =
    `<p>${esc(user.email)} · ${user.role === "ADMIN" ? "Administrator" : "Customer"}</p>` +
    (user.role === "CUSTOMER"
      ? `<button class="item" role="switch" aria-checked="${user.mfa}" data-act="${user.mfa ? "disable" : "mfa"}">${icon("shield-check")}<span>Want to authenticate yourself?<small>Google Authenticator · ${user.mfa ? "Enabled" : "Optional"}</small></span><i class="toggle"></i></button>` +
        row("wallet", "Payment methods", "methods", "Saved references only")
      : "") +
    row("user", "Edit profile", "edit", user.city || "Choose your home city") +
    (user?.role === "ADMIN" ? "" : row("ticket", "My tickets", "to:tickets")) +
    row("heart", "Saved events", "to:saved") +
    (user.role === "ADMIN" || cfg.payment === "DEMO"
      ? ""
      : row("wallet", "Payments & refunds", "to:payments")) +
    row("bell", "Notifications", "to:inbox") +
    row(
      "shield-check",
      "Security",
      "security",
      user.mfa ? "Authenticator enabled" : "Set up two-factor login",
    ) +
    row("log-out", "Sign out", "logout");
}
function menu() {
  openPanel("menu", "Menu");
  content.innerHTML =
    row("compass", "Explore events", "to:home") +
    row("map-pin", city || "All cities", "city") +
    (user?.role === "ADMIN" ? "" : row("ticket", "My tickets", "to:tickets")) +
    row("heart", "Saved events", "to:saved") +
    row("bell", "Notifications", "to:inbox") +
    row("user", user ? "My account" : "Sign in", "account") +
    (user?.role === "ADMIN"
      ? row("settings", "Admin dashboard", "to:admin")
      : "") +
    row("info", "Help & contact", "to:help");
}
function cityPicker() {
  openPanel("cities", "Choose your city");
  content.innerHTML = ["", ...new Set(events.map(cityOf).sort())]
    .map(
      (c) =>
        `<button class="item" data-act="city-set" data-city="${esc(c)}">${icon("map-pin")}${esc(c || "All cities")}${city === c ? icon("check") : ""}</button>`,
    )
    .join("");
}
function chooseCity(c) {
  city = c;
  profile();
  resetFilters();
  go("home");
}
function resetFilters() {
  category = "All";
  sort = "date";
  budget = Infinity;
  when = "any";
  heroIndex = 0;
  $("#query").value = "";
}
function field(name, label, type = "text", value = "", attrs = "required") {
  return `<label>${esc(label)}<input type="${type}" name="${name}" value="${esc(value)}" ${attrs}></label>`;
}
const otp = () =>
  field(
    "otp",
    "Authenticator code (if enabled)",
    "text",
    "",
    'inputmode="numeric" maxlength="6" autocomplete="one-time-code"',
  );
const passFields = () =>
  field(
    "password",
    "New password",
    "password",
    "",
    'required autocomplete="new-password"',
  ) +
  field(
    "confirm",
    "Repeat new password",
    "password",
    "",
    'required autocomplete="new-password"',
  ) +
  "<small>Use 10+ characters including uppercase, lowercase, a digit and a symbol. Limit 72 bytes.</small>";
function formPanel(title, html, submit, fn) {
  openPanel("form", title);
  content.innerHTML = `<form>${html}<button class="primary">${esc(submit)}</button></form>`;
  const f = content.querySelector("form");
  f.onsubmit = async (ev) => {
    ev.preventDefault();
    const b = f.querySelector(".primary");
    b.disabled = true;
    text("#error", "");
    try {
      const data = Object.fromEntries(new FormData(f));
      if (data.confirm !== undefined && data.password !== data.confirm)
        throw Error("Passwords do not match.");
      await fn(data, f);
    } catch (e) {
      problem(e);
    } finally {
      b.disabled = false;
    }
  };
}
function security() {
  openPanel("security", "Account security");
  content.innerHTML =
    (user.mfa
      ? '<p class="good">Two-factor authentication is on.</p>'
      : row("shield-check", "Enable authenticator app", "mfa")) +
    row("lock-keyhole", "Change password", "change-pass") +
    row("smartphone", "Sign out other devices", "revoke");
}
async function signOut(remote = true) {
  if (remote) await api("logout", {});
  user = null;
  notices = [];
  saved = [];
  lease = null;
  selected = null;
  city = "";
  profile();
  resetFilters();
  go("home");
}
async function signedIn(account) {
  user = account;
  modal.close();
  city = user.city || "";
  resetFilters();
  await pullAccount();
  await restore();
  go(user.role === "ADMIN" ? "admin" : "home");
  notice("Welcome, " + (user.displayName || user.username) + "!");
}

function emailEntry(email) {
  formPanel(
    "Reset password",
    field(
      "email",
      "Account email",
      "email",
      email.includes("@") ? email : "",
      'required autocomplete="email"',
    ),
    "Send email code",
    (data, form) => requestEmailCode("reset", data, form),
  );
}
async function login(data) {
  const result = await api("login", data);
  if (!result.challenge) return signedIn(result);
  formPanel(
    "Verify your sign-in",
    "<p>Enter the current code from your authenticator app.</p>" +
      field(
        "otp",
        "Authenticator code",
        "text",
        "",
        "required autocomplete=one-time-code inputmode=numeric pattern=[0-9]{6} maxlength=6",
      ),
    "Verify and sign in",
    async (d) =>
      signedIn(await api("login/verify", { ...d, nonce: result.challenge })),
  );
  $("#content input").focus();
}
async function requestEmailCode(purpose, data, source) {
  const reset = purpose === "reset",
    register = purpose === "register";
  const request = { purpose, email: data.email, username: data.username };
  await api("email-code", request);
  if (!source.isConnected || !modal.open) return;
  formPanel(
    "Check your email",
    `<p class="delivery">${register ? "We requested a code for" : "If eligible, you’ll receive a code at"} <strong>${esc(data.email)}</strong>. It expires in 5 minutes.</p>` +
      field(
        "emailCode",
        "Six-digit email code",
        "text",
        "",
        "required inputmode='numeric' autocomplete='one-time-code' pattern='[0-9]{6}' maxlength='6'",
      ) +
      (reset ? passFields() : "") +
      (register ? "" : otp()) +
      '<button type="button" class="link" id="resend"></button>',
    reset ? "Update password" : "Verify & create account",
    async (values, form) => {
      const payload = { ...data, ...values };
      if (reset) {
        await api("reset", payload);
        modal.close();
        await signOut(false);
        notice("Password updated. Sign in with your new password.");
      } else {
        await signedIn(await api("register", payload));
      }
    },
  );
  const button = $("#resend"),
    input = $("[name=emailCode]");
  input.focus();
  let until = Date.now() + 30000;
  function tick() {
    const seconds = Math.ceil((until - Date.now()) / 1000);
    button.disabled = seconds > 0;
    button.textContent = !Number.isFinite(seconds)
      ? "Sending…"
      : seconds > 0
        ? "Resend in " + seconds + "s"
        : "Resend code";
  }
  tick();
  const timer = setInterval(tick, 1000);
  dispose = () => clearInterval(timer);
  button.onclick = async () => {
    until = Infinity;
    button.disabled = true;
    try {
      await api("email-code", request);
      until = Date.now() + 30000;
      if (!button.isConnected) return;
      text("#error", "");
      input.value = "";
      input.focus();
      notice("Check your inbox for the latest code.");
    } catch (e) {
      until = 0;
      problem(e);
    } finally {
      tick();
    }
  };
}

function customer() {
  if (!user) {
    openAuth();
    return false;
  }
  return true;
}
async function pullAccount() {
  [saved, notices] = user
    ? await Promise.all([api("saved"), api("notifications")])
    : [[], []];
  profile();
}
function fav(e) {
  return `<button class="save ${saved.includes(e.id) ? "liked" : ""}" data-act="fav:${e.id}" aria-label="${saved.includes(e.id) ? "Unsave" : "Save"} ${esc(e.title)}" aria-pressed="${saved.includes(e.id)}">${icon("heart")}</button>`;
}
function nav(label, target, cls = "outline", i = "") {
  return `<a class="${cls}" href="#${target}">${esc(label)} ${i ? icon(i) : ""}</a>`;
}
function meta(e) {
  return `<div class="meta"><span>${icon("calendar-days")}${day(e.starts_at)} · ${time(e.starts_at)}</span><span>${icon("map-pin")}${esc(e.venue)}</span></div>`;
}
function banner(list) {
  if (!list.length) return "";
  const e = list[heroIndex % list.length];
  return `<section class="hero ${e.poster === "afterglow" ? "rock" : ""}"><img src="${art(e)}" alt="" fetchpriority="high"><div class="hero-copy"><div class="label"><i></i>${e.category === "Music" ? "Live in concert" : esc(e.category)} <b>/</b> ${esc(cityOf(e))}</div><h1>${esc(e.title)}</h1>${meta(e)}
 <div class="actions">${nav("View event", "event/" + e.id, "primary", "arrow-up-right")}<span>From <strong>${money(e.base_price)}</strong></span></div></div>
 ${list.length > 1 ? `<div class="arrows"><button data-act="prev" aria-label="Previous feature">${icon("chevron-left")}</button><span>${(heroIndex % list.length) + 1} / ${list.length}</span><button data-act="next" aria-label="Next feature">${icon("chevron-right")}</button></div>` : ""}</section>`;
}
function card(e) {
  return `<article class="event"><a href="#event/${e.id}"><div class="art"><img src="${art(e)}" loading="lazy" alt=""><span class="tag">${esc(e.category)}</span></div>
 <div class="cardBody"><div class="cal"><strong>${fmt(e.starts_at, { day: "numeric" })}</strong>${fmt(e.starts_at, { month: "short" })}</div><div><h3>${esc(e.title)}</h3><p>${esc(e.venue)}</p><span>${money(e.base_price)} onwards</span></div></div></a>${fav(e)}</article>`;
}
function empty(title, sub) {
  return `<div class="empty">${icon("compass")}<h2>${esc(title)}</h2><p>${esc(sub)}</p><button data-act="clear" class="outline">Explore all events</button></div>`;
}
function available() {
  const q = $("#query").value.toLowerCase().trim();
  return events
    .filter(
      (e) =>
        (!city || cityOf(e) === city) &&
        (category === "All" || category === e.category) &&
        e.base_price <= budget &&
        (when === "any" ||
          new Date(e.starts_at) - Date.now() <= Number(when) * 86400000) &&
        [e.title, e.venue, e.category, e.language, e.description].some((x) =>
          x.toLowerCase().includes(q),
        ),
    )
    .sort((a, b) =>
      sort === "price"
        ? a.base_price - b.base_price
        : new Date(a.starts_at) - new Date(b.starts_at),
    );
}
let featured = [];
function grid(list) {
  return `<div class="cards">${list.map(card).join("")}</div>`;
}
function home() {
  const list = available().filter(
      (e, i, arr) =>
        e.category !== "Movies" || arr.findIndex((m) => sameMovie(m, e)) === i,
    ),
    isFiltered =
      $("#query").value.trim() ||
      category !== "All" ||
      budget < Infinity ||
      when !== "any" ||
      sort !== "date";
  featured = [1, 5, 7, 6, ...list.map((x) => x.id)]
    .filter((id, i, all) => all.indexOf(id) === i)
    .map((id) => list.find((x) => x.id === id))
    .filter(Boolean)
    .slice(0, 4);
  main.innerHTML = `${lease ? resume() : ""}
 ${!isFiltered ? banner(featured) : ""}
 <div class="categories">${Object.entries(categories)
   .map(
     ([c, i], idx) =>
       `<button data-act="cat:${c}" class="cat c${idx} ${c === category ? "active" : ""}" aria-pressed="${c === category}">${icon(i)}${c === "All" ? "All events" : c}</button>`,
   )
   .join("")}</div>
 <div class="between section"><h2>${isFiltered ? "Matching events" : city ? "Coming up in " + esc(city) : "Coming up soon"} <small>${list.length}</small></h2><div class="actions">${isFiltered ? '<button class="link" data-act="clear">Reset</button>' : ""}<button class="outline" data-act="filters">${icon("sliders-horizontal")} Filters</button></div></div>
 ${list.length ? grid(list) : empty("No events found", "Try another city, category or date.")}
 ${!isFiltered && list.length ? `<section class="venues"><h2>Explore by city</h2><div class="city-grid">${[...new Set(events.map(cityOf))].map((c) => `<button data-act="city-set" data-city="${esc(c)}">${icon("map-pin")}${esc(c)} ${icon("arrow-up-right")}</button>`).join("")}</div></section>` : ""}`;
}
function filters() {
  formPanel(
    "Find your plans",
    '<label>Date<select name="when"><option value="any">Any date</option><option value="7">Next 7 days</option><option value="30">Next 30 days</option></select></label><label>Starting price<select name="budget"><option value="Infinity">Any price</option><option value="500">Up to ₹500</option><option value="1000">Up to ₹1,000</option></select></label><label>Sort by<select name="sort"><option value="date">Soonest first</option><option value="price">Lowest price first</option></select></label>',
    "Show events",
    (d) => {
      when = d.when;
      sort = d.sort;
      budget = Number(d.budget);
      modal.close();
      home();
    },
  );
  for (const [k, v] of Object.entries({ budget, sort, when }))
    content.querySelector("select[name=" + k + "]").value = v;
}
function sameMovie(a, b) {
  return (
    a.category === "Movies" &&
    a.title === b.title &&
    a.venue === b.venue &&
    a.language === b.language
  );
}
function slots(e) {
  if (e.category !== "Movies") return "";
  const list = events.filter((x) => sameMovie(x, e));
  return (
    '<h3>Showtimes · IST</h3><div class="slots">' +
    list
      .map(
        (x) =>
          `<a class="${x.id === e.id ? "dark" : "outline"}" href="#event/${x.id}">${day(x.starts_at)} · ${time(x.starts_at)}</a>`,
      )
      .join("") +
    "</div>"
  );
}
function details(e) {
  const related = events
    .filter(
      (x) =>
        x.id !== e.id &&
        !sameMovie(x, e) &&
        (x.category === e.category || cityOf(x) === cityOf(e)),
    )
    .slice(0, 4);
  main.innerHTML = `<a href="#home" class="back">${icon("arrow-left")} All events</a>
 <div class="detail"><section><div class="poster"><img alt="" src="${art(e)}">${fav(e)}</div><div class="actions"><span class="pill">${esc(e.category)}</span><span>${esc(e.language)} · ${e.minutes} min · ${esc(e.age)}</span></div>
 <h2>About this event</h2><p>${esc(e.description)}</p></section>
 <aside class="box"><h1>${esc(e.title)}</h1><p>${icon("calendar-days")}${date(e.starts_at)}</p><p>${icon("map-pin")}${esc(e.venue)}</p><hr><p>Starting from <strong>${money(e.base_price)}</strong></p>
 <p>${e.capacity} ${e.layout === "Ground" ? "standing passes · No assigned seats" : "seats · " + esc(e.layout)}</p>${slots(e)}
 ${user?.role === "ADMIN" ? adminButtons(e) : ""}
 ${user?.role === "ADMIN" ? "" : nav(e.layout === "Ground" ? "Choose pass" : "Choose seats", "seats/" + e.id, "primary", "arrow-right")}<button data-act="share" class="link">${icon("share-2")} Share event</button></aside></div>
 ${related.length ? ' <h2 class="section">You might also like</h2>' + grid(related) : ""}`;
}

function openAuth(register = false, after) {
  openPanel("auth", register ? "Create account" : "Sign in");
  content.append($("#auth").content.cloneNode(true));
  const form = $("#account"),
    fields = form.elements;
  $("#uname").hidden = $("#match").hidden = !register;
  fields.username.required = fields.confirm.required = register;
  fields.password.autocomplete = register ? "new-password" : "current-password";
  text("#submit", register ? "Send email code" : "Sign in");
  text(
    "#switch",
    register ? "Already registered? Sign in" : "Create new account",
  );
  $("#switch").onclick = () => openAuth(!register, after);
  $("#forgot").hidden = register;
  if (!register) {
    text("#identity", "Username or email");
    fields.email.type = "text";
    fields.email.autocomplete = "username";
  }
  $("#forgot").onclick = () => emailEntry(fields.email.value);
  const feedback = (el, msg, good = false) => {
    el.nextElementSibling.className = good ? "good" : "bad";
    el.nextElementSibling.textContent = msg;
  };
  if (register) {
    for (const field of ["username", "email"]) {
      const el = fields[field];
      let timer,
        seq = 0;
      el.oninput = () => {
        clearTimeout(timer);
        const n = ++seq,
          value = el.value.trim();
        feedback(el, "");
        if (!value) return;
        if (field === "username" && !/^[a-z0-9_]{3,24}$/i.test(value))
          return feedback(el, "Use 3–24 letters, numbers or underscores.");
        if (field === "email" && !/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(value))
          return feedback(el, "Enter a valid email.");
        timer = setTimeout(async () => {
          try {
            const { taken } = await api("availability", { field, value });
            if (n === seq)
              feedback(el, taken ? "Already registered" : "Available", !taken);
          } catch (e) {
            if (n === seq) feedback(el, e.message);
          }
        }, 380);
      };
    }
    const validate = () => {
      const p = fields.password.value,
        q = fields.confirm.value;
      const missing = [
        [p.length >= 10, "10 characters"],
        [/[a-z]/.test(p), "lowercase"],
        [/[A-Z]/.test(p), "uppercase"],
        [/[0-9]/.test(p), "number"],
        [/[^a-z0-9\s]/i.test(p), "symbol"],
        [new TextEncoder().encode(p).length <= 72, "maximum 72 bytes"],
      ]
        .filter(([ok]) => !ok)
        .map(([, label]) => label);
      feedback(
        fields.password,
        missing.length
          ? "Required · " + missing.join(", ")
          : "Password meets requirements",
        !missing.length,
      );
      feedback(
        fields.confirm,
        !q ? "" : q === p ? "Passwords match" : "Passwords do not match",
        q === p,
      );
      fields.password.setCustomValidity(
        missing.length ? "Meet all password requirements." : "",
      );
      fields.confirm.setCustomValidity(
        p !== q ? "Passwords do not match." : "",
      );
    };
    fields.password.oninput = fields.confirm.oninput = validate;
    validate();
  }
  form.onsubmit = async (e) => {
    e.preventDefault();
    const submit = fields.namedItem("submit");
    submit.disabled = true;
    try {
      const data = Object.fromEntries(new FormData(form));
      if (register) await requestEmailCode("register", data, form);
      else await login(data);
    } catch (err) {
      problem(err);
    } finally {
      submit.disabled = false;
    }
  };
}

function ask(title, message, yes) {
  formPanel(
    title,
    `<p>${esc(message)}</p><button type="button" class="outline" id="no">Cancel</button>`,
    "Yes",
    async () => {
      await yes();
      modal.close();
    },
  );
  $("#no").onclick = () => modal.close();
  $("#no").focus();
}
async function methods() {
  const list = await api("methods");
  openPanel("methods", "Payment methods");
  content.innerHTML =
    "<p>Private references for your account. No money will be charged.</p>" +
    list
      .map(
        (m) =>
          `<div class="between method"><strong>${esc(m.kind)} · ${m.kind === "UPI" ? "" : "•••• "}${esc(m.hint)}</strong><button class="link" data-act="remove-method:${m.id}">Remove</button></div>`,
      )
      .join("") +
    '<button class="primary" data-act="add-method">Add payment method</button>';
}
function addMethod() {
  formPanel(
    "Save a reference",
    '<label>Method<select name="kind"><option>UPI</option><option>Debit</option><option>Credit</option></select></label><div id="hint"></div><small>Never enter a full card number, PIN or CVV.</small>',
    "Save reference",
    async (d) => {
      await api("methods", d);
      await methods();
      notice("Reference saved.");
    },
  );
  const type = $("#content select");
  type.onchange = () =>
    ($("#hint").innerHTML =
      type.value === "UPI"
        ? field(
            "hint",
            "UPI ID",
            "text",
            "",
            "required maxlength=97 autocomplete=off",
          )
        : field(
            "hint",
            "Last four digits only",
            "text",
            "",
            "required maxlength=4 pattern=[0-9]{4} inputmode=numeric autocomplete=off",
          ));
  type.onchange();
}
