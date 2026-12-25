// One metre per world unit. Geometry is shared across chairs. Render only on interaction.
import * as THREE from "three";
import { RoundedBoxGeometry } from "three/examples/jsm/geometries/RoundedBoxGeometry.js";
export function mount(target, label, cinema) {
  const renderer = new THREE.WebGLRenderer({
    antialias: true,
    alpha: false,
    preserveDrawingBuffer: true,
  });
  renderer.setPixelRatio(Math.min(devicePixelRatio, 2));
  const scene = new THREE.Scene(),
    camera = new THREE.PerspectiveCamera(54, 1, 0.035, 65);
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
  camera.rotation.order = "YXZ";
  const yaw0 = Math.atan2(camera.position.x, camera.position.z);
  const pitch0 = Math.atan2(
    2.48 - camera.position.y,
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
  scene.background = new THREE.Color(0x100916);
  scene.add(new THREE.HemisphereLight(0xe1dbff, 0x845a80, 1.35));
  light(0, 4, 3, cinema ? 0x93cbff : 0xfcb5fc, 75, 16);
  light(-4, 3, 7, 0x9055ff, 36, 14);
  light(4, 3, 9, 0xff6034, 35, 14);
  box(0, -0.22, 7, 14, 0.4, 22, 0x292132);
  box(0, 6.6, 7, 14, 0.3, 22, 0x161425);
  for (let i = 0; i < 17; i++) {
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
  for (let r = 0; r < 8; r++) {
    const y = r * 0.19;
    box(0, y - 0.12, z(r), 12.6, 0.23, 1.065, 0x2c2531);
    for (const side of [-1, 1])
      glow(side * 2.61, y, z(r) - 0.49, 0.7, 0.016, 0.032, 0xfd903e);
    for (let n = 1; n <= 12; n++) {
      if (r === row && n === col) continue;
      const X = x(n),
        Z = z(r);
      box(X, y + 0.34, Z, 0.62, 0.64, 0.33, 0x201824, 0.06);
      box(X, y + 0.51, Z - 0.15, 0.59, 0.14, 0.48, 0x891e38, 0.055);
      box(X, y + 0.77, Z + 0.105, 0.61, 0.8, 0.16, 0x851f32, 0.075).rotation.x =
        0.11;
      box(X, y + 0.8, Z + 0.19, 0.55, 0.57, 0.064, 0x48142a, 0.03).rotation.x =
        0.11;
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
  const tex = new THREE.TextureLoader().load(
    cinema ? "/img/lunar.webp" : "/img/bloom.webp",
    render,
  );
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
    tex.dispose();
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
