(async () => {
  const status = document.querySelector("#status"),
    btn = document.querySelector("#pay"),
    id = location.hash.slice(1);
  try {
    if (!/^[a-f0-9-]{36}$/.test(id) || !window.Razorpay) throw Error();
    const { token } = await (await fetch("/api/csrf")).json();
    const result = await fetch("/api/checkout/" + id, {
      method: "POST",
      headers: { "X-CSRF-Token": token, "Content-Type": "application/json" },
      body: "{}",
    });
    const data = await result.json();
    if (!result.ok || data.method !== "RAZORPAY") throw Error();
    status.textContent =
      "Amount due ₹" +
      data.amount / 100 +
      ". A ticket appears after payment verification.";
    btn.hidden = false;
    btn.onclick = () =>
      new Razorpay({
        key: data.key,
        amount: data.amount,
        currency: "INR",
        name: "Sightline",
        order_id: data.order,
        handler: () => location.replace("/#payments"),
        theme: { color: "#db382b" },
      }).open();
    btn.click();
  } catch {
    status.textContent =
      "Checkout unavailable or your hold has ended. Check your payment status before trying again.";
  }
})();
