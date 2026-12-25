// One metre per world unit. Geometry is shared across chairs. Render only on interaction.
import * as THREE from "three";
import { RoundedBoxGeometry } from "three/examples/jsm/geometries/RoundedBoxGeometry.js";
export function mount(target, label, show, poster) {
  const cinema = show.layout === "Cinema",
    stadium = show.layout === "Stadium",
    rows = Math.ceil(show.capacity / 12);

  const renderer = new THREE.WebGLRenderer({
    antialias: true,
    alpha: false,
    preserveDrawingBuffer: true,
  });
  renderer.setPixelRatio(Math.min(devicePixelRatio, 2));
  const scene = new THREE.Scene(),
    camera = new THREE.PerspectiveCamera(54, 1, 0.035, 360);
  const canvas = renderer.domElement;
  target.replaceChildren(canvas);
  canvas.tabIndex = 0;
  canvas.ariaLabel =
    "Simulated auditorium. Drag or use arrow keys to look around.";
  const x = (n) => (n - 6.5) * 0.72 + (n <= 3 ? -0.9 : n >= 10 ? 0.9 : 0),
    z = (n) => 6.4 + n * 1.06;
  const row = label.charCodeAt(0) - 65,
    col = Number(label.slice(1));
  camera.position.set(x(col), 1.22 + row * 0.19, z(row));
  if (stadium) {
    const index = row * 12 + col - 1,
      ring = Math.floor(index / 72);
    const angle =
      (2 * Math.PI * ((index % 72) + 0.5)) /
      Math.min(72, show.capacity - ring * 72);
    camera.position.set(
      Math.sin(angle) * (74 + ring * 4),
      5.6 + ring * 2.6,
      Math.cos(angle) * (74 + ring * 4),
    );
  }
  camera.rotation.order = "YXZ";
  const yaw0 = Math.atan2(camera.position.x, camera.position.z);
  const pitch0 = Math.atan2(
    (stadium ? 0 : 2.48) - camera.position.y,
    Math.hypot(camera.position.x, camera.position.z),
  );
  let yaw = yaw0,
    pitch = pitch0,
    zoom = 1,
    closed = false;
  function render() {
    if (closed) return;
    camera.rotation.set(pitch, yaw, 0, "YXZ");
    camera.fov = THREE.MathUtils.clamp(54 / zoom, 28, 91);
    camera.updateProjectionMatrix();
    renderer.render(scene, camera);
  }
  const mats = new Map(),
    shapes = new Map();
  function material(color, lit = true) {
    const key = color + ":" + lit;
    if (!mats.has(key))
      mats.set(
        key,
        lit
          ? new THREE.MeshStandardMaterial({ color, roughness: 0.72 })
          : new THREE.MeshBasicMaterial({ color }),
      );
    return mats.get(key);
  }
  function mesh(geometry, mat, X, Y, Z) {
    const m = new THREE.Mesh(geometry, mat);
    m.position.set(X, Y, Z);
    scene.add(m);
    return m;
  }
  function box(X, Y, Z, w, h, d, color, round = 0, lit = true) {
    const key = [w, h, d, round].join(",");
    if (!shapes.has(key))
      shapes.set(
        key,
        round
          ? new RoundedBoxGeometry(w, h, d, 2, round)
          : new THREE.BoxGeometry(w, h, d),
      );
    return mesh(shapes.get(key), material(color, lit), X, Y, Z);
  }
  const glow = (X, Y, Z, w, h, d, color) =>
    box(X, Y, Z, w, h, d, color, 0, false);
  const light = (X, Y, Z, color, power, dist) => {
    const l = new THREE.PointLight(color, power, dist);
    l.position.set(X, Y, Z);
    scene.add(l);
  };
  let tex;
  if (stadium) {
    const football =
      /football|soccer/i.test(show.title) || show.poster === "football";
    const concert = show.category !== "Sports";
    scene.background = new THREE.Color(concert ? 0x191333 : 0x90c9ed);
    scene.add(
      new THREE.HemisphereLight(0xfff3dc, 0x4b5571, concert ? 1.8 : 2.45),
    );
    const sun = new THREE.DirectionalLight(0xffecd4, 1.85);
    sun.position.set(-45, 90, 20);
    scene.add(sun);
    const grass = concert ? 0x232138 : 0x25864c;
    box(0, -0.3, 0, 205, 0.5, 205, grass);
    function disc(x, z, r, color, y = 0) {
      const m = mesh(new THREE.CircleGeometry(r, 96), material(color), x, y, z);
      m.rotation.x = -Math.PI / 2;
    }
    function ring(r, width, color, y) {
      const m = mesh(
        new THREE.RingGeometry(r - width, r, 128),
        material(color, false),
        0,
        y,
        0,
      );
      m.rotation.x = -Math.PI / 2;
    }
    if (!concert) {
      if (football) {
        for (let i = 0; i < 14; i++)
          box(
            (i - 6.5) * 7.5,
            0,
            0,
            7.5,
            0.05,
            68,
            i % 2 ? 0x368e4e : 0x3f9b50,
          );
        for (const d of [-1, 1]) {
          for (const z of [-34, 34])
            glow(0, 0.05, z, 105, 0.05, 0.25, 0xffffff);
          for (const x of [52.5, 36])
            glow(x * d, 0.05, 0, 0.24, 0.06, x === 36 ? 40 : 68, 0xffffff);
          for (const z of [-20, 20])
            glow(44 * d, 0.05, z, 16.5, 0.05, 0.22, 0xffffff);
          for (const z of [-3.7, 3.7])
            glow(52.5 * d, 1.25, z, 0.23, 2.5, 0.23, 0xffffff);
          glow(52.5 * d, 2.5, 0, 0.22, 0.22, 7.6, 0xffffff);
        }
        ring(9.2, 0.22, 0xffffff, 0.1);
        glow(0, 0.08, 0, 0.22, 0.06, 68, 0xffffff);
      } else {
        for (let i = 6; i > 0; i--)
          disc(0, 0, i * 10, i % 2 ? 0x399455 : 0x43a25b, 0.02 * (7 - i));
        ring(60, 0.35, 0xffffff, 0.22);
        ring(27, 0.15, 0xd8edc7, 0.22);
        box(0, 0.19, 0, 3.5, 0.1, 22, 0xd4b37d);
        for (const d of [-1, 1]) {
          glow(0, 0.26, d * 9, 4, 0.02, 0.15, 0xffffff);
          for (const x of [-0.2, 0, 0.2])
            glow(x, 0.72, 10 * d, 0.09, 1, 0.1, 0xffefad);
        }
      }
      for (let i = 0; i < (football ? 22 : 13); i++) {
        const x = football
          ? 42 * Math.sin(i * 7)
          : i < 2
            ? 0
            : 45 * Math.cos(i * 4);
        const z = football
          ? 28 * Math.cos(i * 3)
          : i < 2
            ? i * 18 - 9
            : 39 * Math.sin(i * 5);
        box(
          x,
          1,
          z,
          0.68,
          1.45,
          0.57,
          i < (football ? 11 : 2) ? 0xf54b28 : 0x1747b9,
        );
        box(x, 1.91, z, 0.4, 0.42, 0.4, 0xa26a51, 0.1);
      }
    } else {
      box(0, 7, -24, 57, 16, 10, 0x111022);
      for (let j = -6; j <= 6; j++) {
        glow(j * 4, 10, -18, 3.5, 11, 1, j % 2 ? 0xff6258 : 0x9343f1);
        glow(j * 4, 16, -18, 0.6, 0.6, 0.6, 0xffedc2);
      }
      for (let j = -12; j <= 12; j++)
        for (let i = 0; i < 13; i++)
          glow(
            j * 1.9,
            1.7,
            -9 + 4 * i,
            0.38,
            0.5,
            0.35,
            (i + j) % 3 ? 0xca89fc : 0xffcd67,
          );
    }
    for (let i = 0; i < 64; i++) {
      const a = (i * Math.PI) / 32;
      for (let step = 0; step < 7; step++) {
        const radius = 71 + step * 4;
        const m = box(
          Math.sin(a) * radius,
          step * 2,
          Math.cos(a) * radius,
          radius * 0.101,
          3.1,
          4.3,
          (i + step) % 3 ? 0x233d6c : 0x4974a0,
        );
        m.rotation.y = a;
        if (i % 4 === 0)
          glow(
            Math.sin(a) * radius,
            step * 2 + 1.6,
            Math.cos(a) * radius,
            0.8,
            0.2,
            4.2,
            0xffad49,
          ).rotation.y = a;
      }
      glow(
        Math.sin(a) * 69,
        1,
        Math.cos(a) * 69,
        7,
        1.9,
        0.23,
        i % 3 ? 0xf25e51 : 0xffddbd,
      ).rotation.y = a;
      if (i % 8 === 4) {
        box(Math.sin(a) * 90, 19, Math.cos(a) * 90, 0.7, 38, 0.7, 0x3b4155);
        for (let j = 0; j < 3; j++)
          glow(
            Math.sin(a) * 90,
            36 + j * 1.3,
            Math.cos(a) * 90,
            11,
            1,
            0.4,
            0xfffbe3,
          ).rotation.y = a;
      }
    }
  } else {
    scene.background = new THREE.Color(0x100916);
    scene.add(new THREE.HemisphereLight(0xe1dbff, 0x845a80, 1.35));
    light(0, 4, 3, cinema ? 0x93cbff : 0xfcb5fc, 75, 16);
    light(-4, 3, 7, 0x9055ff, 36, 14);
    light(4, 3, 9, 0xff6034, 35, 14);
    box(0, -0.22, 7, 14, 0.4, 22, 0x292132);
    box(0, 9.5, 15, 14, 0.3, 40, 0x161425);
    for (let i = 0; i < 10 + rows; i++) {
      box(0, 6.3, i, 13, 0.19, 0.16, 0x332d49);
      for (const side of [-1, 1]) {
        box(side * 6.5, 2.8, i, 0.19, 7, 1.04, 0x1c1730);
        box(
          side * 6.28,
          2.9,
          i,
          0.32,
          6,
          0.85,
          i % 2 ? 0x532345 : 0x341831,
          0.04,
        );
        glow(side * 6.1, 3.1, i, 0.04, 3.2, 0.032, 0xd16b40);
        if (i % 3 === 0) glow(side * 4.4, 6.17, i, 0.15, 0.06, 0.15, 0xefba9f);
      }
    }
    for (let r = 0; r < rows; r++) {
      const y = r * 0.19;
      box(0, y - 0.12, z(r), 12.6, 0.23, 1.065, 0x2c2531);
      for (const side of [-1, 1])
        glow(side * 2.61, y, z(r) - 0.49, 0.7, 0.016, 0.032, 0xfd903e);
      for (let n = 1; n <= 12; n++) {
        if (r * 12 + n > show.capacity || (r === row && n === col)) continue;
        const X = x(n),
          Z = z(r);
        box(X, y + 0.34, Z, 0.62, 0.64, 0.33, 0x201824, 0.06);
        box(
          X,
          y + 0.51,
          Z - 0.15,
          0.59,
          0.14,
          0.48,
          cinema ? 0x891e38 : 0x24468c,
          0.055,
        );
        box(
          X,
          y + 0.77,
          Z + 0.105,
          0.61,
          0.8,
          0.16,
          cinema ? 0x851f32 : 0x243168,
          0.075,
        ).rotation.x = 0.11;
        box(
          X,
          y + 0.8,
          Z + 0.19,
          0.55,
          0.57,
          0.064,
          0x48142a,
          0.03,
        ).rotation.x = 0.11;
        box(X, y + 1.025, Z + 0.195, 0.49, 0.045, 0.036, 0xa6545a, 0.01);
        for (const side of [-1, 1])
          box(
            X + 0.32 * side,
            y + 0.64,
            Z - 0.07,
            0.085,
            0.13,
            0.52,
            0x181620,
            0.036,
          );
      }
    }
    box(0, 3, -0.7, 14, 7, 0.15, 0x191322);
    const sw = cinema ? 9.8 : 7.35,
      sh = cinema ? 4.14 : 3.55;
    box(0, 2.95, -0.3, sw + 0.25, sh + 0.25, 0.17, 0x080614);
    tex = new THREE.TextureLoader().load(poster, render);
    tex.colorSpace = THREE.SRGBColorSpace;
    mesh(
      new THREE.PlaneGeometry(sw, sh),
      new THREE.MeshBasicMaterial({ map: tex }),
      0,
      2.95,
      -0.17,
    );
    if (!cinema) {
      box(0, 0.35, 0.47, 11, 0.7, 2.12, 0x1d142b);
      glow(0, 0.61, 1.55, 11, 0.043, 0.035, 0xfa6790);
      box(0, 5.34, 0.32, 11, 0.16, 0.2, 0x2d243c);
      for (const side of [-1, 1]) {
        for (let j = 0; j < 3; j++) {
          glow(
            side * (4.05 + 0.43 * j),
            2.82,
            0.05,
            0.14,
            4.06,
            0.07,
            j % 2 ? 0xff7855 : 0xb77aff,
          );
          box(
            side * 4.96,
            1.08 + 0.77 * j,
            0.85,
            0.65,
            0.73,
            0.75,
            0x15101d,
            0.04,
          );
        }
      }
      box(0, 1.13, 0.7, 2.48, 0.88, 0.75, 0x1c1223);
      glow(0, 1.46, 1.08, 2.28, 0.03, 0.04, 0xffb47d);
      for (let j = -5; j <= 5; j++) {
        const X = j * 0.94;
        box(X, 5.1, 0.42, 0.34, 0.38, 0.36, 0x140f20, 0.055);
        glow(X, 4.92, 0.58, 0.22, 0.09, 0.08, 0xffead7);
        const start = new THREE.Vector3(X, 4.92, 0.56),
          end = new THREE.Vector3(-X * 0.48, 0.75, 1.45);
        const v = end.clone().sub(start);
        const beam = mesh(
          new THREE.CylinderGeometry(0.85, 0.048, v.length(), 24, 1, true),
          new THREE.MeshBasicMaterial({
            color: j % 2 ? 0xa36cff : 0xff8951,
            opacity: 0.037,
            transparent: true,
            blending: THREE.AdditiveBlending,
            depthWrite: false,
            side: THREE.DoubleSide,
          }),
          0,
          0,
          0,
        );
        beam.position.copy(start).lerp(end, 0.5);
        beam.quaternion.setFromUnitVectors(
          new THREE.Vector3(0, 1, 0),
          v.normalize(),
        );
      }
    }
  }
  const clamp = THREE.MathUtils.clamp;
  function turn(v, h) {
    yaw = clamp(yaw + v, yaw0 - 1.4, yaw0 + 1.4);
    pitch = clamp(pitch + h, -0.65, 0.83);
    render();
  }
  let drag;
  canvas.onpointerdown = (e) => {
    canvas.setPointerCapture(e.pointerId);
    drag = [e.clientX, e.clientY];
  };
  canvas.onpointermove = (e) => {
    if (!drag) return;
    turn(
      ((e.clientX - drag[0]) * 0.004) / zoom,
      ((e.clientY - drag[1]) * 0.004) / zoom,
    );
    drag = [e.clientX, e.clientY];
  };
  canvas.onlostpointercapture = () => (drag = null);
  canvas.onkeydown = (e) => {
    const d = {
      ArrowUp: [0, 0.07],
      ArrowDown: [0, -0.07],
      ArrowLeft: [0.07, 0],
      ArrowRight: [-0.07, 0],
    }[e.key];
    if (d) {
      e.preventDefault();
      turn(...d);
    }
  };
  document.querySelector("#in").onclick = () => {
    zoom = clamp(zoom + 0.2, 0.65, 1.9);
    render();
  };
  document.querySelector("#out").onclick = () => {
    zoom = clamp(zoom - 0.2, 0.65, 1.9);
    render();
  };
  document.querySelector("#reset").onclick = () => {
    yaw = yaw0;
    pitch = pitch0;
    zoom = 1;
    render();
  };
  function size() {
    const w = target.clientWidth,
      h = target.clientHeight;
    if (!w || !h) return;
    camera.aspect = w / h;
    renderer.setSize(w, h, false);
    render();
  }
  const observer = new ResizeObserver(size);
  observer.observe(target);
  size();
  return () => {
    closed = true;
    observer.disconnect();
    tex?.dispose();
    scene.traverse((m) => {
      if (m.isMesh) {
        m.geometry.dispose();
        m.material.dispose();
      }
    });
    renderer.dispose();
    renderer.forceContextLoss();
  };
}
