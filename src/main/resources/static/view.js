// Right-handed venue coordinates in metres. z increases from the stage toward the audience.
// Rotate the camera toward the centre of the stage, then project each world vertex.
function drawView(canvas, label, cinema) {
  const ctx = canvas.getContext("2d"),
    w = canvas.width,
    h = canvas.height;
  const row = label.charCodeAt(0) - 65,
    col = Number(label.slice(1));
  const xAt = (n) => (n - 6.5) * 0.72 + (n <= 3 ? -0.9 : n >= 10 ? 0.9 : 0);
  const zAt = (r) => 6.3 + 1.06 * r;
  const x = xAt(col),
    z = zAt(row),
    eye = 1.18 + 0.19 * row;
  const yaw = Math.atan2(-x, z),
    c = Math.cos(yaw),
    s = Math.sin(yaw),
    focal = w * 0.68,
    pitch = Math.atan2(2.55 - eye, Math.hypot(x, z)),
    cp = Math.cos(pitch),
    sp = Math.sin(pitch);
  function project([X, Y, Z]) {
    const dx = X - x,
      dz = z - Z,
      forward = dx * s + dz * c,
      depth = forward * cp + (Y - eye) * sp;
    if (depth < 0.12) return null;
    return [
      w * 0.5 + (focal * (dx * c - dz * s)) / depth,
      h * 0.52 - (focal * ((Y - eye) * cp - forward * sp)) / depth,
    ];
  }
  function poly(vertices, fill) {
    const pts = vertices.map(project);
    if (pts.some((p) => !p)) return;
    ctx.beginPath();
    pts.forEach(([a, b], i) => (i ? ctx.lineTo(a, b) : ctx.moveTo(a, b)));
    ctx.closePath();
    ctx.fillStyle = fill;
    ctx.fill();
  }
  function panel(l, b, r, t, d, fill) {
    poly(
      [
        [l, b, d],
        [r, b, d],
        [r, t, d],
        [l, t, d],
      ],
      fill,
    );
  }
  function gradient(top, bottom, ...colors) {
    const g = ctx.createLinearGradient(0, top, 0, bottom);
    colors.forEach((a, i) => g.addColorStop(i / (colors.length - 1), a));
    return g;
  }
  function glow(pt, r, color) {
    const p = project(pt);
    if (!p) return;
    const [a, b] = p,
      g = ctx.createRadialGradient(a, b, 0, a, b, r);
    g.addColorStop(0, color);
    g.addColorStop(1, "transparent");
    ctx.fillStyle = g;
    ctx.fillRect(a - r, b - r, r * 2, r * 2);
  }
  ctx.fillStyle = gradient(0, h, "#090917", "#251948", "#0c0d20", "#090a14");
  ctx.fillRect(0, 0, w, h);
  for (let i = -12; i <= 12; i++) {
    poly(
      [
        [i, 5.5, -2],
        [i + 0.08, 5.5, -2],
        [i + 0.08, 5.5, z - 0.3],
        [i, 5.5, z - 0.3],
      ],
      "#39314d",
    );
  }
  for (const side of [-1, 1]) {
    for (let i = 0; i < 15; i++) {
      const X = side * 6.4;
      poly(
        [
          [X, 0, i - 2],
          [X, 5.5, i - 2],
          [X, 5.5, i - 1.1],
          [X, 0, i - 1.1],
        ],
        i % 2 ? "#20192f" : "#2d1c40",
      );
      glow([X, 2.6, i - 2], w * 0.05, "#cb6fff55");
    }
  }
  const sw = cinema ? 4.75 : 3.65;
  panel(-5.85, 0.1, 5.85, 5.4, -0.5, "#0c0917");
  panel(-sw - 0.1, 0.85, sw + 0.1, 4.99, -0.22, "#513785");
  const top = project([0, 4.9, -0.2])[1],
    bottom = project([0, 1, -0.2])[1];
  panel(
    -sw,
    1,
    sw,
    4.9,
    -0.2,
    gradient(top, bottom, "#301a73", "#b447bc", "#ff856d", "#ffb962"),
  );
  const circle = [];
  for (let i = 0; i < 80; i++)
    circle.push([
      1.1 * Math.cos((i * Math.PI) / 40),
      2.55 + 1.1 * Math.sin((i * Math.PI) / 40),
      -0.19,
    ]);
  poly(circle, gradient(top, bottom, "#fffae8", "#ffeb8e", "#ff715d"));
  for (let layer = 0; layer < 3; layer++) {
    const points = [[-sw, 1, -0.18]];
    for (let i = 0; i <= 32; i++) {
      const a = ((i - 16) * sw) / 16;
      points.push([
        a,
        1.62 +
          0.24 * Math.abs(a) +
          0.27 * Math.sin(i * 0.77 + layer) +
          0.13 * Math.cos(i * 3) -
          layer * 0.25,
        -0.18,
      ]);
    }
    poly([...points, [sw, 1, -0.18]], ["#ac438b", "#672d83", "#271649"][layer]);
  }
  if (!cinema) {
    for (let i = -6; i <= 6; i++) {
      if (Math.abs(i) > 4)
        panel(
          i * 0.83 - 0.14,
          0.68,
          i * 0.83 + 0.14,
          4.8,
          0,
          i % 2 ? "#f684bc" : "#9956fe",
        );
      const a = i * 0.79;
      poly(
        [
          [a - 0.05, 5.1, 0.4],
          [a + 0.05, 5.1, 0.4],
          [-a * 0.63 + 0.63, 0.72, 1],
          [-a * 0.63 - 0.63, 0.72, 1],
        ],
        i % 2 ? "#ad8bff32" : "#ff93d531",
      );
      glow([a, 5.08, 0.4], w * 0.06, "#fff1ffcc");
      panel(a - 0.06, 5, a + 0.06, 5.15, 0.4, "#fff9ff");
    }
    poly(
      [
        [-5, 0.64, -0.25],
        [5, 0.64, -0.25],
        [5, 0.64, 1.45],
        [-5, 0.64, 1.45],
      ],
      "#643877",
    );
    panel(-5, 0.05, 5, 0.64, 1.45, "#161027");
    panel(-5, 0.55, 5, 0.6, 1.46, "#ff93ca");
    for (let i = -5; i <= 5; i++)
      glow([i * 0.92, 0.7, 1.48], w * 0.04, "#ff9adc99");
    panel(-0.8, 0.64, 0.8, 1.43, 0.8, "#171126");
    panel(-0.74, 1.26, 0.74, 1.32, 0.81, "#b974fc");
  }
  for (let r = 0; r < row; r++) {
    const d = zAt(r),
      y = r * 0.19;
    for (let n = 1; n <= 12; n++) {
      const a = xAt(n);
      if (!project([a - 0.33, y, d]) || !project([a + 0.33, y, d])) continue;
      panel(a - 0.33, y, a + 0.33, y + 0.74, d, "#0b091b");
      const back = [
        [a - 0.31, y + 0.18, d],
        [a - 0.31, y + 0.88, d],
        [a - 0.23, y + 0.96, d],
        [a + 0.23, y + 0.96, d],
        [a + 0.31, y + 0.88, d],
        [a + 0.31, y + 0.18, d],
      ];
      poly(back, "#8362b4");
      poly(
        back.map(([u, v, t]) => [u, v - 0.025, t + 0.02]),
        gradient(
          project(back[2])[1],
          project(back[0])[1],
          "#352750",
          "#171229",
          "#0e0b1a",
        ),
      );
    }
  }
  const vignette = ctx.createRadialGradient(
    w / 2,
    h / 2,
    h * 0.26,
    w / 2,
    h / 2,
    w * 0.6,
  );
  vignette.addColorStop(0, "transparent");
  vignette.addColorStop(1, "#050410ad");
  ctx.fillStyle = vignette;
  ctx.fillRect(0, 0, w, h);
}

function stadiumFallback(canvas, label, show) {
  const c = canvas.getContext("2d"),
    r = label.charCodeAt(0) - 65;
  c.fillStyle = "#9dd1f6";
  c.fillRect(0, 0, 1440, 788);
  c.translate(720 + (Number(label.slice(1)) - 6.5) * 32, 370 - r * 3);
  for (let i = 0; i < 12; i++) {
    c.fillStyle = i % 2 ? "#1d355a" : "#385489";
    c.fillRect(-980, i * 17 - 210, 1960, 17);
  }
  c.fillStyle = "#248458";
  c.fillRect(-1000, -6, 2000, 780);
  c.scale(1 - 0.013 * r, 0.32 + 0.014 * r);
  c.strokeStyle = "white";
  c.lineWidth = 6;
  if (show.category === "Sports") {
    c.beginPath();
    c.arc(0, 540, 500, 0, 7);
    c.stroke();
    c.fillStyle = "#dbbf96";
    if (show.poster === "football") {
      c.strokeRect(-660, 80, 1320, 910);
      c.strokeRect(-2, 80, 4, 910);
    } else c.fillRect(-36, 370, 72, 330);
  } else {
    c.fillStyle = "#1a1335";
    c.fillRect(-420, -240, 840, 560);
    c.fillStyle = "#ea5184";
    c.fillRect(-320, -190, 640, 340);
  }
}
