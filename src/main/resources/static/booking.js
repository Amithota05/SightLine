"use strict";
function setLease(l) {
  lease = l || null;
  deadline = performance.now() + (l?.remainingMs || 0);
}
async function restore() {
  setLease(user ? (await api("holds"))[0] : null);
}
function resume() {
  return `<div class="resume between"><span>${icon("hourglass")} You’re holding ${events.find((e) => e.id === lease.showId)?.layout === "Ground" ? "an entry pass" : esc(lease.label)} · <b class="timer"></b></span>${nav("Continue", "seats/" + lease.showId, "link", "arrow-right")}</div>`;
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
  if (e.layout === "Ground") {
    selected = "GA";
    main.innerHTML = `<a href="#event/${e.id}" class="back">← Event details</a><div class="layout"><section class="box"><img class="pass-art" src="${art(e)}" alt=""><h1>${esc(e.title)}</h1>${meta(e)}<p>Open ground · Standing area</p><div id="grid"></div></section><aside class="box" id="summary"></aside></div>`;
    return drawSeats();
  }
  selected = lease?.label || null;
  main.innerHTML = `<a href="#event/${e.id}" class="back">${icon("arrow-left")} Event details</a><div class="seathead"><h1>${esc(e.title)}</h1>${meta(e)}</div>
 <div class="layout"><section class="box map"><div class="between"><h2>Choose a seat</h2><small id="count"></small></div><div class="stage">${e.layout === "Cinema" ? "SCREEN" : e.category === "Sports" ? "FIELD" : "STAGE"}</div><div id="grid"></div><div class="legend">${(e.capacity <= 60 ? [0] : [800, 300, 0]).map((p, i) => `<span class="tier${i}">${money(e.base_price + p)}</span>`).join("")}<span class="chosen">Selected</span><span class="taken">Unavailable</span></div></section>
 <aside class="box" id="summary"></aside></div>`;
  drawSeats();
}
function drawSeats() {
  if (!$("#grid")) return;
  if (show.layout === "Ground") {
    const left = seats[0].available;
    $("#grid").innerHTML = `<strong>${left} passes available</strong>`;
    $("#summary").innerHTML =
      `<h2>General admission</h2><p>1 entry pass · ${money(show.base_price)}</p><button data-act="book" id="action" class="primary" ${!left && !lease ? "disabled" : ""}>${lease ? "Confirm demo booking" : !left ? "Sold out" : user ? "Hold pass" : "Sign in to continue"}</button>${lease ? '<p class="timer"></p><button class="link" id="release" data-act="release">Release</button>' : ""}`;
    tick();
    return;
  }
  if (
    selected &&
    !lease &&
    !seats.some((s) => s.label === selected && s.state === "open")
  ) {
    selected = null;
    notice("That seat was just taken. Choose another.");
  }
  const focus = document.activeElement?.id;
  $("#grid").innerHTML = [...new Set(seats.map((s) => s.label[0]))]
    .map(
      (r, i) =>
        `<div class="seatrow"><small>${r}</small>${seats
          .slice(i * 12, i * 12 + 12)
          .map(
            (s, k) =>
              `${[3, 9].includes(k) ? "<i></i>" : ""}<button id="seat-${s.label}" class="seat ${s.label === selected ? "chosen" : s.state === "open" ? "tier" + (show.capacity <= 60 ? 0 : i < 2 ? 0 : i < 5 ? 1 : 2) : "taken"}" aria-pressed="${s.label === selected}" aria-label="${s.label} · ${money(s.price)} · ${s.state}" data-act="pick:${s.label}" ${lease || s.state !== "open" ? "disabled" : ""}>${k + 1}</button>`,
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
    dispose = mod.mount(target, seat, show, art(show));
  } catch {
    if (!target.isConnected) return;
    target.innerHTML = '<canvas width="1440" height="788"></canvas>';
    if (show.layout === "Stadium")
      stadiumFallback(target.firstChild, seat, show);
    else drawView(target.firstChild, seat, show.kind === "Cinema");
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
      if (route === "seats" && show.id === id) {
        if (show.layout === "Ground")
          seats = (await api("events/" + id + "/seats")).seats;
        drawSeats();
      } else if (route === "home") home();
      notice("Place held. Complete your booking before time runs out.");
    } else if (action === "release") {
      await api("holds/" + lease.id, undefined, "DELETE");
      setLease(null);
      selected = null;
      await render(false);
      notice("Hold released.");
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
              `<article class="box ticket ${t.cancelled_at ? "cancelled" : ""}"><img src="${art(t)}" alt=""><div><span class="pill">${t.cancelled_at ? "Cancelled" : t.upcoming ? "Confirmed" : "Past event"}</span><h2>${esc(t.title)}</h2><p>${date(t.starts_at)}<br>${esc(t.venue)}</p>${!t.cancelled_at ? `<small>Ticket v${t.revision} · ${t.ticket_id}</small>` : ""}</div><div class="stub"><h2>${t.layout === "Ground" ? "General admission" : t.label}</h2><p>${money(t.price)}</p>${!t.cancelled_at && t.upcoming ? `<button class="link" data-act="cancel:${t.id}">Cancel my ticket</button>` : ""}</div></article>`,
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
function adminButtons(e) {
  return `<div class="actions"><button class="outline" data-act="update:${e.id}">Edit</button><button class="outline" data-act="move:${e.id}">Reschedule</button><button class="link" data-act="delete:${e.id}">Delete</button></div>`;
}
function editEvent(e) {
  formPanel(
    "Edit show details",
    field("title", "Title", "text", e.title) +
      field("language", "Language", "text", e.language) +
      field("age", "Age guidance", "text", e.age) +
      `<label>Description<textarea name="description" maxlength="1800" required>${esc(e.description)}</textarea></label><small>Changes apply to this showtime. Use Reschedule to move tickets.</small>`,
    "Save changes",
    async (data) => {
      await api("admin/events/" + e.id + "/edit", {
        ...data,
        edition: e.edition,
      });
      events = await api("events");
      await render(false);
      notice("Show updated.");
    },
  );
}
let adminFilter = "";
function adminPage(rows, payments) {
  const stats = new Map(rows.map((x) => [x.id, x]));
  const total = (k) => rows.reduce((a, x) => a + Number(x[k]), 0);
  const capacity = events.reduce((a, e) => a + e.capacity, 0);
  const sold = total("sold"),
    held = total("held");
  const lines = events.map((e) => ({ ...e, ...stats.get(e.id) }));
  const groups = Object.keys(categories)
    .slice(1)
    .map((k) => {
      const group = lines.filter((x) => x.category === k);
      const sum = (field) =>
        group.reduce((a, x) => a + Number(x[field] || 0), 0);
      return [k, sum("sold"), sum("capacity")];
    })
    .filter((a) => a[2] > 0)
    .sort((a, b) => b[1] - a[1]);
  return `<section class="console"><div class="between"><div><small>SIGHTLINE / ORGANIZER</small><h1>Admin dashboard</h1></div><button class="primary" data-act="add">+ Add event</button></div>
  <div class="kpis">${[
    ["Showtimes", events.length],
    ["Confirmed", sold],
    ["On hold", held],
    ["Open", capacity - held - sold],
    ["Cancelled", total("cancelled")],
    ["Ticket value", money(total("face_value"))],
  ]
    .map(([k, v]) => `<div><small>${k}</small><h2>${v}</h2></div>`)
    .join("")}</div>
  <small>Upcoming shows · Ticket value is the face value of active bookings, before any payment.</small></section>
  <div class="opgrid"><div class="box"><h2>Occupancy by category</h2>${groups.map(([k, n, c]) => `<div class="metric"><span>${k}</span><progress max="${c}" value="${n}"></progress><b>${n} / ${c}</b></div>`).join("")}</div>
  <div class="box"><h2>Highest attendance</h2>${
    lines
      .filter((x) => x.sold > 0)
      .sort((a, b) => b.sold - a.sold)
      .slice(0, 5)
      .map(
        (x) =>
          `<a class="rank" href="#event/${x.id}">${esc(x.title)}<strong>${x.sold} sold</strong></a>`,
      )
      .join("") || "<p>Confirmed bookings will appear here.</p>"
  }<button class="outline" data-act="export">Download sales CSV</button></div></div>
  ${payments.length ? transactions(payments, true) : ""}
  <div class="between section"><h2>Manage events</h2><input id="adminSearch" type="search" aria-label="Filter shows" placeholder="Filter by title, city or venue" value="${esc(adminFilter)}"></div>
  <div id="roster">${lines.map((e) => `<article class="box roster"><img src="${art(e)}" alt=""><div><a href="#event/${e.id}"><b>${esc(e.title)}</b></a><p>${date(e.starts_at)} · ${esc(e.venue)}</p><small>${e.layout} · ${e.sold || 0} / ${e.capacity} sold · ${e.held || 0} held · ${money(e.face_value || 0)}</small></div>${adminButtons(e)}</article>`).join("")}</div>`;
}
function filterAdmin() {
  adminFilter = $("#adminSearch").value;
  document
    .querySelectorAll(".roster")
    .forEach(
      (r) =>
        (r.hidden = !r.textContent
          .toLowerCase()
          .includes(adminFilter.toLowerCase())),
    );
}
async function exportSales() {
  const rows = await api("admin/stats");
  const csv = [
    "show_id,title,sold,held,cancelled,face_value_inr",
    ...rows.map((r) => {
      const title = events.find((e) => e.id === r.id)?.title || "";
      return [
        r.id,
        '"' + ("'" + title).replaceAll('"', '""') + '"',
        r.sold,
        r.held,
        r.cancelled,
        r.face_value,
      ].join(",");
    }),
  ].join("\r\n");
  const a = document.createElement("a");
  a.download = "sightline-sales.csv";
  a.href = URL.createObjectURL(new Blob([csv], { type: "text/csv" }));
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 1000);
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
 ${field("price", "Starting price (₹)", "number", "", 'required min="1" max="99000"')}<div class="pair"><label>Venue type<select name="layout"><option>Hall</option><option>Cinema</option><option>Stadium</option><option>Ground</option></select></label>${field("capacity", "Capacity", "number", 96, 'required min="1" max="999"')}</div>
 <small>Numbered venues up to 312 seats (12 per row). Above 60 seats, front rows +₹800 and middle rows +₹300. Ground allows up to 999 standing passes.</small>
 <div id="moreTimes"></div><button type="button" class="outline" id="moreSlot">+ Add another showtime</button>
 <label>Description<textarea name="description" required maxlength="1800"></textarea></label>
 <label>Artwork<select name="poster">${["stage", "cricket", "football", "lunar", "mix", "comic", "clay", "table", "studio", "art", "road", "ocean"].map((c) => "<option>" + c + "</option>").join("")}</select></label>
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
      d.capacity = Number(d.capacity);
      d.extra = [...document.querySelectorAll("#moreTimes input")]
        .filter((x) => x.value)
        .map((x) => instant(x.value));
      d.price = Number(d.price);
      d.minutes = Number(d.minutes);
      const result = await api("admin/events", d);
      events = await api("events");
      go("admin");
      notice("Published " + result.count + " showtime(s).");
    },
  );

  const type = $("#content [name=category]"),
    layout = $("#content [name=layout]");
  type.onchange = () =>
    (layout.value =
      type.value === "Movies"
        ? "Cinema"
        : type.value === "Sports"
          ? "Stadium"
          : "Hall");
  $("#moreSlot").onclick = () => {
    const box = $("#moreTimes");
    box.insertAdjacentHTML(
      "beforeend",
      '<label>Extra start (IST) · clear to omit<input type="datetime-local"></label>',
    );
    if (box.children.length === 7) $("#moreSlot").hidden = true;
  };
}
