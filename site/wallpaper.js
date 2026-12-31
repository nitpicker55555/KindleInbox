// Match the reader's fit-relative zoom and edge alignment on a 3:4 preview.
const frame = document.querySelector('#canvas');
const art = frame.querySelector('img');
const zoom = document.querySelector('#zoom');
const percent = document.querySelector('output[for=zoom]');
const anchors = document.querySelectorAll('#align button');
const colors = document.querySelectorAll('[data-color]');
const pointers = new Map();
let anchor = document.querySelector('#align [data-x="0.5"][data-y="0.5"]');
let rotation = 0;
let centerX = 0.5;
let centerY = 0.5;

function dimensions() {
  const ratio = art.naturalWidth / art.naturalHeight;
  const turned = rotation % 180 !== 0;
  const bounds = frame.getBoundingClientRect();
  const aspect = (turned ? 1 / ratio : ratio) / (bounds.width / bounds.height);
  return { bounds, turned, width: Math.min(1, aspect), height: Math.min(1, 1 / aspect) };
}

function clampCenter(center, size) {
  const limit = Math.max(0, size / 2 - 0.08);
  return Math.min(1 + limit, Math.max(-limit, center));
}

function draw() {
  if (!art.naturalWidth) return;
  const fit = dimensions();
  const width = fit.width * zoom.value / 100;
  const height = fit.height * zoom.value / 100;
  if (anchor) {
    centerX = width / 2 + anchor.dataset.x * (1 - width);
    centerY = height / 2 + anchor.dataset.y * (1 - height);
  } else {
    centerX = clampCenter(centerX, width);
    centerY = clampCenter(centerY, height);
  }
  for (const button of anchors) button.setAttribute('aria-pressed', String(button === anchor));
  art.style.left = centerX * 100 + '%';
  art.style.top = centerY * 100 + '%';
  const pixels = fit.turned ? height * fit.bounds.height : width * fit.bounds.width;
  art.style.width = pixels + 'px';
  art.style.transform = 'translate(-50%, -50%) rotate(' + rotation + 'deg)';
  percent.value = zoom.value + '%';
}

function resizeArt(fill) {
  const size = dimensions();
  anchor = document.querySelector('#align [data-x="0.5"][data-y="0.5"]');
  zoom.value = fill ? Math.ceil(100 / Math.min(size.width, size.height)) : 100;
  draw();
}

document.querySelector('#fit').onclick = () => resizeArt(false);
document.querySelector('#fill').onclick = () => resizeArt(true);
document.querySelector('#rotate').onclick = () => {
  rotation = (rotation + 90) % 360;
  draw();
};
zoom.oninput = draw;
for (const button of anchors) {
  button.onclick = () => { anchor = button; draw(); };
}
for (const button of colors) {
  button.onclick = () => {
    frame.style.backgroundColor = button.dataset.color;
    const fit = dimensions();
    if (zoom.value * Math.min(fit.width, fit.height) >= 100) resizeArt(false);
    for (const item of colors) item.setAttribute('aria-pressed', String(item === button));
  };
}

function span() {
  const [first, second] = pointers.values();
  return Math.hypot(first.clientX - second.clientX, first.clientY - second.clientY);
}

frame.onpointerdown = event => {
  if (pointers.size >= 2) return;
  frame.setPointerCapture(event.pointerId);
  pointers.set(event.pointerId, event);
};
frame.onpointermove = event => {
  const last = pointers.get(event.pointerId);
  if (!last) return;
  if (pointers.size === 2) {
    const before = span();
    pointers.set(event.pointerId, event);
    if (before > 0) zoom.value = zoom.value * span() / before;
  } else {
    anchor = null;
    centerX += (event.clientX - last.clientX) / frame.clientWidth;
    centerY += (event.clientY - last.clientY) / frame.clientHeight;
    pointers.set(event.pointerId, event);
  }
  draw();
};
frame.onlostpointercapture = event => pointers.delete(event.pointerId);
art.onload = draw;
new ResizeObserver(draw).observe(frame);
