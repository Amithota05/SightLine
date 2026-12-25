function title(name, description) {
  document.title = name + " · Sightline";
  $('meta[name="description"]').content =
    description ||
    name +
      " on Sightline. Browse upcoming events and manage tickets across Indian cities.";
}
async function render(scroll = true) {
  const n = ++serial;
  if (modal.open) modal.close();
  const [part, id] = location.hash.slice(1).split("/");
  route = part || "home";
  if (scroll) window.scrollTo(0, 0);
  if (route !== "home") $("#query").value = "";
  const e = events.find((x) => x.id === Number(id));
  if (
    ["saved", "tickets", "payments", "admin", "inbox"].includes(route) &&
    !user
  ) {
    history.replaceState(null, "", "/#home");
    route = "home";
    home();
    openAuth();
    return;
  }
  const names = {
    home: "Discover events",
    saved: "Saved events",
    tickets: "My tickets",
    payments: "Payments & refunds",
    inbox: "Notifications",
    help: "Help & contact",
    privacy: "Privacy",
    admin: "Admin dashboard",
  };
  title(names[route] || e?.title || "Page not found", e?.description);
  if (route === "home") {
    home();
    tick();
    return;
  }
  if (route === "event" && e) {
    details(e);
    return;
  }
  if (route === "seats" && e) {
    if (user?.role === "ADMIN") {
      go("event/" + id);
      return;
    }
    title(
      (e.layout === "Ground" ? "Admission for " : "Choose seats for ") +
        e.title,
    );
    if (!$("#grid")) main.innerHTML = "<p>Loading available seats…</p>";
    return seatPage(e, n);
  }
  if (route === "saved") {
    const list = events.filter((e) => saved.includes(e.id));
    main.innerHTML =
      '<h1 class="section">Saved events</h1>' +
      (list.length
        ? grid(list)
        : empty("Your list is empty", "Use the heart on an event to save it."));
    return;
  }
  if (route === "tickets") {
    const data = await api("bookings");
    if (n === serial) main.innerHTML = ticketList(data);
    return;
  }
  if (route === "payments") {
    const data = await api("payments");
    if (n === serial)
      main.innerHTML = `<div class="between section"><h1>Payments & refunds</h1><button class="outline" data-act="refresh">${icon("refresh-cw")} Refresh</button></div><p>Verified payments appear in <a class="link" href="#tickets">My tickets</a>. If you paid and your hold ended, contact support before paying again.</p>${transactions(data)}`;
    return;
  }
  if (route === "inbox") {
    const list = await api("notifications");
    if (n !== serial) return;
    notices = list;
    main.innerHTML =
      '<h1 class="section">Notifications</h1>' +
      (list
        .map(
          (x) =>
            `<div class="box alert"><small>${date(x.occurred_at)}</small><p>${esc(x.message)}</p></div>`,
        )
        .join("") ||
        empty("No updates yet", "Your booking updates will appear here."));
    await Promise.all(
      list
        .filter((x) => !x.seen)
        .map(async (x) => {
          await api("notifications/" + x.event_id + "/seen", {});
          x.seen = true;
        }),
    );
    profile();
    return;
  }
  if (route === "admin" && user.role === "ADMIN") {
    const [stats, payments, live, list] = await Promise.all([
      api("admin/stats"),
      api("admin/payments"),
      api("admin/ongoing"),
      api("events"),
    ]);
    if (n === serial) {
      events = list;
      ongoing = live;
      main.innerHTML = adminPage(stats, payments);
      $("#adminSearch").oninput = filterAdmin;
      filterAdmin();
    }
    return;
  }
  if (route === "privacy") {
    main.innerHTML = `<section class="box copy"><h1>Privacy</h1><p>Sightline stores account information, saved events, reservations and payment references to manage your tickets. The organizer can review sales and payment records.</p><p>Essential cookies keep you signed in and protect form submissions. The customer wallet stores UPI references or a card type and final four digits. Checkout is simulated.</p><p>Use your account menu to change your password or revoke sessions. Contact the organizer about account data or cancellations.</p>${nav("Help & contact", "help")}</section>`;
    return;
  }
  if (route === "help") {
    main.innerHTML = `<section class="box copy"><h1>Help & contact</h1>
  <h3>Where is my ticket?</h3><p>Each confirmed ticket appears in My tickets with its own QR and print option. Check your inbox for the attached pass.</p>
  <h3>Can I cancel?</h3><p>Open My tickets before the show starts and choose Cancel my ticket. Confirm the cancellation in the dialog.</p>
  <h3>What if the date changes?</h3><p>Your seat stays the same. We email a replacement and invalidate the old QR code.</p>
  <h3>Contact the organizer</h3><div class="actions">${/^[+0-9 ()-]+$/.test(cfg.phone) ? `<a class="outline" href="tel:${cfg.phone.replace(/[^+0-9]/g, "")}">${icon("phone")}${esc(cfg.phone)}</a>` : ""}${/^[\w.%+-]+@[\w.-]+\.\w+$/.test(cfg.email) ? `<a class="outline" href="mailto:${esc(cfg.email)}">${icon("mail")}${esc(cfg.email)}</a>` : ""}${!cfg.phone && !cfg.email ? "The organizer has not published contact details." : ""}</div></section>`;
    return;
  }
  main.innerHTML = empty(
    "404 · Page unavailable",
    "The event may have ended or this page may have moved.",
  );
}
async function act(b) {
  const [a, arg] = b.dataset.act.split(":"),
    id = Number(arg);
  switch (a) {
    case "to":
      return go(arg);
    case "city":
      return cityPicker();
    case "city-set":
      return chooseCity(b.dataset.city);
    case "account":
      return account();
    case "logout":
      await signOut();
      notice("Signed out.");
      return;
    case "edit":
      return formPanel(
        "Edit profile",
        field(
          "name",
          "Display name",
          "text",
          user.displayName,
          'maxlength="60"',
        ) +
          `<label>Home city<select name="city"><option value="">All cities</option>${[...new Set(events.map(cityOf))].map((c) => `<option ${user.city === c ? "selected" : ""}>${esc(c)}</option>`).join("")}</select></label>`,
        "Save changes",
        async (d) => {
          user = await api("profile", d);
          chooseCity(user.city);
          notice("Profile updated.");
        },
      );
    case "security":
      return security();
    case "revoke":
      await api("sessions/revoke", {});
      modal.close();
      notice("Other sessions signed out.");
      return;
    case "change-pass":
      return formPanel(
        "Change password",
        field("current", "Current password", "password") + passFields() + otp(),
        "Update password",
        async (d) => {
          await api("password", d);
          await signOut(false);
          notice("Password updated. Sign in again.");
        },
      );
    case "disable":
      return formPanel(
        "Turn off authenticator",
        field("current", "Current password", "password") +
          field(
            "otp",
            "Authenticator code",
            "text",
            "",
            "required inputmode=numeric maxlength=6",
          ),
        "Turn off",
        async (d) => {
          await api("mfa/disable", d);
          user.mfa = false;
          account();
          notice("Authenticator disabled.");
        },
      );
    case "methods":
      return methods();
    case "add-method":
      return addMethod();
    case "remove-method":
      await api("methods/" + arg, undefined, "DELETE");
      await methods();
      notice("Method removed.");
      return;
    case "mfa":
      return formPanel(
        "Set up two-factor login",
        field("current", "Current password", "password"),
        "Continue",
        async (d) => {
          const r = await api("mfa/start", d);
          formPanel(
            "Connect authenticator",
            `<p>Open Google Authenticator, tap + and scan this QR. You can also enter the private setup key manually. Keep it safe for account recovery.</p><img class="qr" alt="Private authenticator setup" src="data:image/png;base64,${r.qr}"><code>${esc(r.secret)}</code>${field("otp", "Six-digit code", "text", "", 'required inputmode="numeric" maxlength="6"')}`,
            "Enable two-factor login",
            async (data) => {
              await api("mfa/enable", data);
              user.mfa = true;
              modal.close();
              notice(
                "Authenticator enabled. Other sessions have been signed out.",
              );
            },
          );
        },
      );
    case "next":
    case "prev":
      heroIndex =
        (heroIndex + (a === "next" ? 1 : featured.length - 1)) %
        featured.length;
      $(".hero").outerHTML = banner(featured);
      return;
    case "cat":
      category = arg;
      heroIndex = 0;
      home();
      return;
    case "filters":
      return filters();
    case "clear":
      city = "";
      profile();
      resetFilters();
      go("home");
      return;
    case "fav": {
      if (!customer()) return;
      const liked = saved.includes(id);
      await api("saved/" + id, {}, liked ? "DELETE" : "POST");
      saved = liked ? saved.filter((x) => x !== id) : [...saved, id];
      notice(liked ? "Removed from saved events." : "Event saved.");
      if (route === "saved") return render(false);
      b.outerHTML = fav(events.find((x) => x.id === id));
      return;
    }
    case "share":
      try {
        await navigator.clipboard.writeText(location.href);
        notice("Event link copied.");
      } catch {
        openPanel("share", "Event link");
        content.textContent = location.href;
      }
      return;
    case "pick":
      if (!lease && !busy) {
        selectSeat(arg);
        if (innerWidth < 850)
          $("#summary").scrollIntoView({ block: "nearest" });
      }
      return;
    case "viewer":
      return viewer();
    case "book":
    case "release":
      return booking(a);
    case "ref":
      return upi(arg, Number(b.dataset.amount));
    case "refresh":
      return render(false);
    case "cancel":
      return ask(
        "Cancel this ticket?",
        "Your ticket will become invalid and the place will reopen for others.",
        async () => {
          await api("bookings/" + arg + "/cancel", {});
          await render(false);
          notice("Ticket cancelled.");
        },
      );
    case "update":
      return editEvent(events.find((x) => x.id === id));
    case "delete": {
      const e = events.find((x) => x.id === id);
      return ask(
        "Delete event?",
        e.title +
          " · " +
          date(e.starts_at) +
          ". This removes this showtime from discovery. Active tickets or holds prevent deletion.",
        async () => {
          await api(
            "admin/events/" +
              id +
              "?edition=" +
              e.edition +
              "&revision=" +
              e.revision,
            undefined,
            "DELETE",
          );
          events = await api("events");
          go("admin");
          notice("Showtime removed.");
        },
      );
    }
    case "print":
      return printPass(arg);
    case "pass": {
      const src = $("#ticket-" + arg + " .printPass").src;
      openPanel("pass", "Admit one", true);
      content.innerHTML = `<img class="digital" src="${esc(src)}" alt="QR admission pass"><a class="outline" href="${esc(src)}" download="Sightline-ticket.png">Save ticket</a>`;
      return;
    }
    case "gate":
      return gate(id);
    case "price": {
      const e = events.find((x) => x.id === id);
      return formPanel(
        "Edit ticket price",
        field(
          "price",
          "Base price in rupees",
          "number",
          e.base_price,
          'required min="1" max="99000"',
        ) +
          "<p>Tier differences and confirmed bookings stay unchanged. Live holds block price edits.</p>",
        "Save price",
        async (d) => {
          await api("admin/events/" + id + "/price", {
            price: Number(d.price),
            edition: e.edition,
          });
          events = await api("events");
          await render(false);
          notice("Price updated.");
        },
      );
    }
    case "refund":
      return ask(
        "Submit refund?",
        "Send this amount back through Razorpay. Check the payment and amount before continuing.",
        async () => {
          await api("admin/refunds/" + arg, {});
          await render(false);
          notice("Refund submitted. Check the provider status.");
        },
      );
    case "export":
      return exportSales();
    case "add":
      return addEvent();
    case "move": {
      const e = events.find((x) => x.id === id);
      return formPanel(
        "Reschedule " + e.title,
        "<p>Active tickets will be replaced. Unconfirmed holds will expire.</p>" +
          field("date", "New date and time (IST)", "datetime-local"),
        "Reschedule event",
        async (d) => {
          const r = await api("admin/events/" + id + "/reschedule", {
            startsAt: instant(d.date),
            revision: e.revision,
          });
          await restore();
          events = await api("events");
          await render(false);
          notice("Event moved. Tickets reissued · " + r.reissued);
        },
      );
    }
    case "reject":
    case "approve":
    case "refunded":
      if (
        confirm(
          a === "approve"
            ? "Have you matched the reference, amount and payer against the bank deposit?"
            : a === "refunded"
              ? "Has the money already been returned to the customer?"
              : "Reject this reference?",
        )
      ) {
        await api("admin/payments/" + arg + "/" + a, {});
        await render(false);
        notice("Payment record updated.");
      }
      return;
  }
}
document.addEventListener("click", async (ev) => {
  const b = ev.target.closest("[data-act]");
  if (!b) {
    if (ev.target.closest('a[href="#home"]')) {
      resetFilters();
      if (route === "home") home();
    }
    return;
  }
  if (b.disabled) return;
  b.disabled = true;
  try {
    await act(b);
  } catch (e) {
    problem(e);
  } finally {
    b.disabled = false;
  }
});
$("#profile").onclick = account;
$("#city").onclick = cityPicker;
$("#menu").onclick = menu;
$("#tickets").onclick = () => go("tickets");
$("#bell").onclick = () => go("inbox");
$("#query").oninput = () => {
  if (route !== "home") {
    history.pushState(null, "", "/#home");
    route = "home";
    serial++;
    title("Search events");
    category = "All";
  }
  heroIndex = 0;
  home();
};
window.addEventListener("hashchange", () => render().catch(problem));
async function poll() {
  if (polling || document.hidden || busy || modal.open) return;
  polling = true;
  try {
    const n = serial,
      u = user;
    const [list, msg, holds] = await Promise.all([
      api("events"),
      u ? api("notifications") : [],
      u ? api("holds") : [],
    ]);
    if (n !== serial || u !== user || busy) return;
    const fresh = msg.find(
      (x) => !x.seen && !notices.some((y) => x.event_id === y.event_id),
    );
    const changed = JSON.stringify(events) !== JSON.stringify(list),
      leaseChanged = lease?.id !== holds[0]?.id;
    events = list;
    notices = msg;
    profile();
    setLease(holds[0]);
    if (fresh) notice(fresh.message);
    if (
      !modal.open &&
      ((["admin", "payments"].includes(route) &&
        !document.activeElement?.matches("button,a,input,select")) ||
        (changed &&
          ["event", "admin", "home", "seats", "saved"].includes(route)) ||
        (leaseChanged && ["seats", "home"].includes(route)) ||
        (fresh && ["tickets", "payments", "inbox"].includes(route)))
    )
      await render(false);
    else if (route === "seats" && $("#grid") && !modal.open) {
      const data = await api("events/" + show.id + "/seats");
      if (
        n === serial &&
        !busy &&
        data.revision === show.revision &&
        JSON.stringify(data.seats) !== JSON.stringify(seats)
      ) {
        seats = data.seats;
        drawSeats();
      }
    }
  } finally {
    polling = false;
  }
}
async function init() {
  text("#copyright", "© " + new Date().getFullYear() + " Sightline");
  [cfg, events, user] = await Promise.all([
    api("config"),
    api("events"),
    api("me").catch((e) => {
      if (e.status === 401) return null;
      throw e;
    }),
  ]);
  text(
    "#mode",
    (cfg.payment === "DEMO"
      ? "Demo checkout · No money collected"
      : cfg.payment === "UPI"
        ? "Manual UPI verification"
        : "Razorpay checkout") + " · Times in IST",
  );
  const links = $("footer .links");
  if (/^[+0-9 ()-]+$/.test(cfg.phone)) {
    const a = document.createElement("a");
    a.href = "tel:" + cfg.phone.replace(/[^+0-9]/g, "");
    a.textContent = cfg.phone;
    links.append(a);
  }
  if (/^[\w.%+-]+@[\w.-]+\.\w+$/.test(cfg.email)) {
    const a = document.createElement("a");
    a.href = "mailto:" + cfg.email;
    a.textContent = cfg.email;
    links.append(a);
  }
  city = user?.city || "";
  await Promise.all([pullAccount(), restore()]);
  await render();
  setInterval(tick, 400);
  setInterval(() => poll().catch(problem), 6500);
}
init().catch((e) => {
  main.innerHTML =
    '<div class="empty"><h2>Could not load events</h2><a href="/" class="primary">Retry</a></div>';
  problem(e);
});
