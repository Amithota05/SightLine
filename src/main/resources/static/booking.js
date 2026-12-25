"use strict";
function setLease(l) {
  lease = l || null;
  deadline = performance.now() + (l?.remainingMs || 0);
}
async function restore() {
  setLease(user ? (await api("holds"))[0] : null);
}
function resume() {
  return `<div class="resume between"><span>${icon("hourglass")} You’re holding ${esc(lease.label)} · <b class="timer"></b></span>${nav("Continue", "seats/" + lease.showId, "link", "arrow-right")}</div>`;
}
function tick() {
  if (!lease) return;
  const n = Math.max(0, Math.ceil((deadline - performance.now()) / 1000));
  document
    .querySelectorAll(".timer")
    .forEach(
      (el) =>
        (el.textContent =
          Math.floor(n / 60) + ":" + String(n % 60).padStart(2, "0")),
    );
  if (!n && !busy) {
    setLease(null);
    selected = null;
    notice("Your hold ended. Check payments before booking again.");
    if (["home", "seats"].includes(route)) render(false).catch(problem);
  }
}
async function seatPage(e, n) {
  if (lease && lease.showId !== e.id) {
    main.innerHTML =
      resume() +
      empty(
        "One hold at a time",
        "Finish or release your current seat before choosing another.",
      );
    return;
  }
  const map = await api("events/" + e.id + "/seats");
  if (n !== serial) return;
  if (map.revision !== e.revision) {
    events = await api("events");
    notice("Schedule changed. Check the new time.");
    go("event/" + e.id);
    return;
  }
  seats = map.seats;
  show = e;
  selected = lease?.label || null;
  main.innerHTML = `<a href="#event/${e.id}" class="back">${icon("arrow-left")} Event details</a><div class="seathead"><h1>${esc(e.title)}</h1>${meta(e)}</div>
 <div class="layout"><section class="box map"><div class="between"><h2>Choose a seat</h2><small id="count"></small></div><div class="stage">${e.kind === "Cinema" ? "SCREEN" : "STAGE"}</div><div id="grid"></div><div class="legend">${[800, 300, 0].map((p, i) => `<span class="tier${i}">${money(e.base_price + p)}</span>`).join("")}<span class="chosen">Selected</span><span class="taken">Unavailable</span></div></section>
 <aside class="box" id="summary"></aside></div>`;
  drawSeats();
}
function drawSeats() {
  if (!$("#grid")) return;
  if (
    selected &&
    !lease &&
    !seats.some((s) => s.label === selected && s.state === "open")
  ) {
    selected = null;
    notice("That seat was just taken. Choose another.");
  }
  const focus = document.activeElement?.id;
  $("#grid").innerHTML = [..."ABCDEFGH"]
    .map(
      (r, i) =>
        `<div class="seatrow"><small>${r}</small>${seats
          .slice(i * 12, i * 12 + 12)
          .map(
            (s, k) =>
              `${[3, 9].includes(k) ? "<i></i>" : ""}<button id="seat-${s.label}" class="seat ${s.label === selected ? "chosen" : s.state === "open" ? "tier" + (i < 2 ? 0 : i < 5 ? 1 : 2) : "taken"}" aria-pressed="${s.label === selected}" aria-label="${s.label} · ${money(s.price)} · ${s.state}" data-act="pick:${s.label}" ${lease || s.state !== "open" ? "disabled" : ""}>${k + 1}</button>`,
          )
          .join("")}<small>${r}</small></div>`,
    )
    .join("");
  if (focus?.startsWith("seat-"))
    document.getElementById(focus)?.focus({ preventScroll: true });
  text(
    "#count",
    seats.filter((x) => x.state === "open" && x.label !== lease?.label).length +
      " available",
  );
  summary();
}
function summary() {
  const s = seats.find((x) => x.label === selected);
  $("#summary").innerHTML = s
    ? `<div class="between"><h2>Row ${selected[0]} · Seat ${selected.slice(1)}</h2><b class="pill">${selected}</b></div>
 <button data-act="viewer" id="viewer" class="viewBtn">${icon("move-3d")} View from my seat ${icon("expand")}</button>
 <div class="between"><span>1 ticket</span>${money(s.price)}</div><hr><div class="between"><h3>Total</h3><h2>${money(s.price)}</h2></div>
 <button class="primary" id="action" data-act="book">${!user ? "Sign in to continue" : !lease ? "Hold seat " + selected : cfg.payment === "DEMO" ? "Confirm demo booking" : "Proceed to pay"} ${icon("arrow-right")}</button>
 ${lease ? `<div class="between"><span>Held · <b class="timer"></b></span><button class="link" id="release" data-act="release">Release</button></div>` : "<small>Only a hold reserves your seat.</small>"}`
    : `<div class="prompt">${icon("armchair")}<h2>No seat selected</h2><p>Tap a seat to check its price and preview the view.</p></div>`;
  tick();
}
async function viewer() {
  const seat = selected;
  if (!seat) return;
  openPanel("viewer", show.title + " · " + seat, true);
  content.innerHTML = `<div id="viewport"></div><div class="between"><span id="guide">Drag to look around · Simulated view</span><div class="actions"><button class="square" id="out" aria-label="Zoom out">${icon("minus")}</button><button class="square" id="reset" aria-label="Reset view">${icon("rotate-ccw")}</button><button class="square" id="in" aria-label="Zoom in">${icon("plus")}</button></div></div>`;
  const target = $("#viewport");
  try {
    const mod = await import("/vendor/hall.js");
    if (!target.isConnected) return;
    dispose = mod.mount(target, seat, show.kind === "Cinema");
  } catch {
    if (!target.isConnected) return;
    target.innerHTML = '<canvas width="1440" height="788"></canvas>';
    drawView(target.firstChild, seat, show.kind === "Cinema");
    text("#guide", "Simulated perspective · 3D unavailable on this browser");
    $("#guide").nextElementSibling.hidden = true;
  }
}
async function booking(action) {
  if (!customer() || busy || !selected) return;
  busy = true;
  const button = $("#action");
  button.disabled = true;
  try {
    if (!lease) {
      const id = show.id;
      setLease(
        await api("holds", {
          showId: id,
          label: selected,
          revision: show.revision,
        }),
      );
      if (route === "seats" && show.id === id) drawSeats();
      else if (route === "home") home();
      notice("Seat held. Complete your booking before time runs out.");
    } else if (action === "release") {
      await api("holds/" + lease.id, undefined, "DELETE");
      setLease(null);
      selected = null;
      await render(false);
      notice("Seat released.");
    } else if (cfg.payment === "DEMO") {
      await api("holds/" + lease.id + "/confirm", {});
      setLease(null);
      selected = null;
      go("tickets");
      notice("Booking confirmed. Your ticket is ready.");
    } else if (cfg.payment === "UPI") await upi(lease.id);
    else location.assign("/checkout.html#" + lease.id);
  } catch (e) {
    await restore();
    if (route === "seats") await render(false);
    throw e;
  } finally {
    busy = false;
    button.disabled = false;
  }
}
async function upi(id, amount) {
  if (!amount) amount = (await api("checkout/" + id, {})).amount;
  const active = lease?.id === id;
  formPanel(
    "UPI · " + money(amount / 100),
    (active
      ? `<img class="qr" src="/api/upi.png" alt="Organizer UPI QR"><p>Check the payee and pay exactly ${money(amount / 100)}. Only pay during your hold. Bank verification is manual. If the hold ends first, verified payments need a refund.</p>`
      : "<p>Hold ended. Do not pay. If you already paid, submit the reference for review.</p>") +
      field(
        "utr",
        "12-digit transaction reference",
        "text",
        "",
        'required pattern="[0-9]{12}" maxlength="12" inputmode="numeric"',
      ),
    "Submit for verification",
    async (d) => {
      await api("payments/" + id + "/reference", d);
      go("payments");
      notice("Reference submitted. Awaiting bank verification.");
    },
  );
}
function ticketList(rows) {
  return (
    `<div class="between section"><h1>My tickets</h1>${rows.length ? '<button class="outline" data-act="print">' + icon("printer") + " Print tickets</button>" : ""}</div>` +
    (rows.length
      ? rows
          .map(
            (t) =>
              `<article class="box ticket ${t.cancelled_at ? "cancelled" : ""}"><img src="${art(t)}" alt=""><div><span class="pill">${t.cancelled_at ? "Cancelled" : t.upcoming ? "Confirmed" : "Past event"}</span><h2>${esc(t.title)}</h2><p>${date(t.starts_at)}<br>${esc(t.venue)}</p>${!t.cancelled_at ? `<small>Ticket v${t.revision} · ${t.ticket_id}</small>` : ""}</div><div class="stub"><h2>${t.label}</h2><p>${money(t.price)}</p>${!t.cancelled_at && t.upcoming ? `<button class="link" data-act="cancel:${t.id}">Cancel my ticket</button>` : ""}</div></article>`,
          )
          .join("")
      : empty("No tickets yet", "Choose an event to get started."))
  );
}
const labels = {
  PENDING: "Awaiting payment",
  REVIEW: "Awaiting review",
  REJECTED: "Reference rejected",
  REFUND_DUE: "Refund due",
  REFUNDED: "Refund recorded",
  PAID: "Payment confirmed",
};
function transactions(rows, admin = false) {
  return (
    rows
      .map((p) => {
        const active = new Date(p.expires_at) > Date.now();
        return `<section class="box transaction"><div><strong>${esc(p.title)} · ${p.label} · ${money(p.amount / 100)}</strong><p>${p.method} · ${p.status === "PENDING" && !active ? "Hold expired" : labels[p.status]}</p><small>${date(p.created_at)} · ${p.id}</small>
  ${admin ? `<p>@${esc(p.username)} · Ref ${esc(p.utr || p.provider_id)} · ${active ? "Hold until " + time(p.expires_at) : "Hold ended"}</p>` : ""}</div><div class="actions">
  ${
    admin
      ? p.status === "REVIEW"
        ? `<button class="outline" data-act="reject:${p.id}">Reject</button><button class="primary" data-act="approve:${p.id}">Verify deposit</button>`
        : `<button class="outline" data-act="refunded:${p.id}">Record completed refund</button>`
      : p.status === "PENDING" && p.method === "UPI"
        ? `<button class="outline" data-act="ref:${p.id}" data-amount="${p.amount}">Enter reference</button>`
        : ""
  }
  </div></section>`;
      })
      .join("") || "<p>No payments here yet.</p>"
  );
}
function adminPage(rows, payments) {
  const stats = new Map(rows.map((s) => [s.id, s.sold]));
  return `<div class="between section"><h1>Admin dashboard</h1><button class="primary" data-act="add">${icon("plus")} Add event</button></div>
 <div class="stats">${[
   ["Upcoming events", events.length],
   ["Active tickets", rows.reduce((a, x) => a + x.sold, 0)],
   ["Payments to review", payments.length],
 ]
   .map(
     ([label, num]) =>
       `<div class="box"><small>${label}</small><h2>${num}</h2></div>`,
   )
   .join("")}</div>
 <h2 class="section">Payments & refunds</h2><p>Match each deposit with your bank statement. Issue refunds through the bank or gateway before recording them.</p>${transactions(payments, true)}
 <h2 class="section">Upcoming events</h2>${events.map((e) => `<section class="box transaction"><img src="${art(e)}" alt=""><div><a href="#event/${e.id}"><strong>${esc(e.title)}</strong></a><p>${date(e.starts_at)} · ${esc(e.venue)}</p></div><span>${stats.get(e.id) || 0} / 96 sold</span><button class="outline" data-act="move:${e.id}">Reschedule</button></section>`).join("")}`;
}
function instant(value) {
  return new Date(value + ":00+05:30").toISOString();
}
function addEvent() {
  formPanel(
    "Create an event",
    field("title", "Event name") +
      `<div class="pair"><label>Category<select name="category">${Object.keys(
        categories,
      )
        .slice(1)
        .map((c) => "<option>" + c + "</option>")
        .join(
          "",
        )}</select></label>${field("language", "Language")}${field("venue", "Venue")}${field("city", "City")}</div>${field("startsAt", "Start date & time (IST)", "datetime-local")}<div class="pair">${field("minutes", "Minutes", "number", 120, 'required min="10" max="720"')}${field("age", "Age guidance", "text", "All ages")}</div>
 ${field("price", "Starting price (₹)", "number", "", 'required min="1" max="99000"')}<small>96 seats · middle rows +₹300 · front rows +₹800</small>
 <label>Description<textarea name="description" required maxlength="1800"></textarea></label>
 <label>Artwork<select name="poster">${["stage", "mix", "comic", "clay", "table", "studio", "art", "road", "ocean"].map((c) => "<option>" + c + "</option>").join("")}</select></label>
 <label>Or upload a poster · JPEG or PNG under 3 MB<input type="file" name="file" accept="image/jpeg,image/png"></label>`,
    "Publish event",
    async (d) => {
      if (d.file.size) {
        if (d.file.size > 3000000) throw Error("File exceeds 3 MB.");
        const form = new FormData();
        form.append("file", d.file);
        d.poster = (await api("admin/posters", form)).poster;
      }
      delete d.file;
      d.startsAt = instant(d.startsAt);
      d.price = Number(d.price);
      d.minutes = Number(d.minutes);
      const result = await api("admin/events", d);
      events = await api("events");
      go("event/" + result.id);
      notice("Event published with 96 available seats.");
    },
  );
}
