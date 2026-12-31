// Each device handles links differently. Keep the caption, menu, and received format together.
const demo = document.querySelector('.demo-window');
const controls = document.querySelectorAll('#demo button[data-sender], #demo button[data-kind], #demo button[data-source]');
const websites = document.querySelector('.web-sources');
const arrival = demo.querySelector('.arrival');
const sendAt = 3180;
const openAt = 5460;
let currentFrame;
const autoMotion = matchMedia('(prefers-reduced-motion: no-preference)').matches;
const devices = { ios: 'iOS', android: 'Android', mac: 'macOS' };
const formats = {
  photo: ['JPG', '图片', 'Photo', '神奈川冲浪里.jpg'],
  pdf: ['PDF', 'PDF', 'PDF', '凯风快晴.pdf'],
  zhihu: ['HTML', '知乎', 'Zhihu', '海浪为什么会卷起来？'],
  wechat: ['HTML', '微信公众号', 'WeChat', '在清晨，沿河走一公里']
};
const previews = {
  photo: ['wave.jpg?v=0f8e1ab1dd', 'demo/photo.webp?v=563402d624'],
  pdf: ['demo/cover.webp?v=75aade46aa', 'demo/pdf.webp?v=873ab3472a'],
  zhihu: ['demo/zhihu-mobile.webp?v=45de6caaba', 'demo/zhihu.webp?v=bcedb41694'],
  wechat: ['demo/wechat-mobile.webp?v=22260a37dc', 'demo/wechat.webp?v=f21c4559d5']
};
const steps = {
  ios: {
    photo: ['在「照片」中选图，点「共享 → 发送到 Kindle」快捷指令。', 'Select a picture in Photos and run the Send to Kindle shortcut in the share sheet.'],
    pdf: ['在「文件」中打开 PDF，点共享菜单里的「发送到 Kindle」。', 'Open the PDF in Files and choose Send to Kindle from the share sheet.'],
    web: ['在 Safari 中共享网页，快捷指令先制作 PDF，再把文件发给 Kindle。', 'Share a Safari page. The shortcut makes a PDF before sending it.']
  },
  android: {
    photo: ['在安卓相册选图，点「分享 → 发送到 Kindle」。', 'Select a picture in your gallery and choose Share → Send to Kindle.'],
    pdf: ['在文件管理器选中 PDF，从系统分享菜单发给 Kindle。', 'Select a PDF in your file manager and use the system share sheet.'],
    web: ['从浏览器分享文章链接，安卓分享端提取正文和配图，Kindle 收到后按页显示。', 'Share an article link. Android extracts the article and available images for paginated reading.']
  },
  mac: {
    photo: ['复制图片，按 ⇧⌘C 打开 ClipEasy，选中图片记录后按 ⌘K 发送。', 'Copy an image. Press ⇧⌘C to open ClipEasy, select the image and press ⌘K.'],
    pdf: ['复制 PDF 文件，按 ⇧⌘C 打开 ClipEasy，选中对应记录，按 ⌘K 发送。', 'Copy a PDF file. Open ClipEasy with ⇧⌘C, select the file and press ⌘K.'],
    web: ['复制文章链接，按 ⇧⌘C 打开 ClipEasy，选中链接后按 ⌘K，将正文作为 HTML 发送。', 'Copy an article link. Open ClipEasy with ⇧⌘C, select the link and press ⌘K to send the article as HTML.']
  }
};
const playlist = [
  ['ios', 'photo'], ['mac', 'pdf'], ['android', 'web', 'zhihu'],
  ['android', 'photo'], ['ios', 'pdf'], ['mac', 'web', 'wechat'],
  ['mac', 'photo'], ['android', 'pdf'], ['ios', 'web', 'zhihu'],
  ['android', 'web', 'wechat'], ['mac', 'web', 'zhihu'], ['ios', 'web', 'wechat']
];
let selection = { sender: 'ios', kind: 'photo', source: 'zhihu' };

function showScene(sender, kind, source = selection.source) {
  selection = { sender, kind, source };
  const lang = document.documentElement.lang === 'en' ? 1 : 0;
  const key = kind === 'web' ? source : kind;
  const [format, zh, en, filename] = formats[key];
  demo.dataset.sender = sender;
  demo.dataset.kind = kind;
  websites.hidden = kind !== 'web';
  for (const button of controls) {
    const {sender, kind, source} = button.dataset;
    const active = sender === selection.sender || kind === selection.kind || source === selection.source;
    button.setAttribute('aria-pressed', String(active));
  }
  const label = kind === 'web' ? (lang ? 'Web · ' : '网页 · ') : '';
  demo.querySelector('.origin b').textContent = devices[sender] + ' · ' + label + (lang ? en : zh);
  const webPDF = kind === 'web' && sender === 'ios';
  const clipboardPNG = kind === 'photo' && sender === 'mac';
  demo.querySelector('.journey span').textContent = webPDF ? 'PDF' : clipboardPNG ? 'PNG' : format;
  document.querySelector('#demo-caption').textContent = steps[sender][kind][lang];
  const [sentImage, receivedImage] = previews[key];
  if (arrival.getAttribute('src') !== receivedImage || (arrival.complete && !arrival.naturalWidth)) arrival.src = receivedImage;
  arrival.alt = filename;
  const paths = senderImages[sender];
  const frame = { sheet: loadArtwork(paths[key]) };
  if (paths.progress) frame.bars = loadArtwork(paths.progress);
  if (sender === 'mac') frame.original = loadArtwork(sentImage);
  currentFrame = frame;
  const assets = [...Object.values(frame), arrival];
  if (assets.every(asset => asset.complete && asset.naturalWidth)) {
    prepareCanvas(frame);
  } else {
    demo.dataset.phase = 'select';
    demo.style.setProperty('--visible', 0);
    senderContext.clearRect(0, 0, senderCanvas.width, senderCanvas.height);
    step('载入演示…', 'Loading demo…');
    Promise.all(assets.map(asset => asset.decode())).then(() => {
      if (frame !== currentFrame) return;
      prepareCanvas(frame);
      drawDemo(sharing.elapsed);
    }).catch(() => {
      if (frame === currentFrame) {
        step('载入失败，点选上方内容重试', 'Choose a content type to retry');
        for (const [url, image] of artwork) {
          if (image.complete && !image.naturalWidth) artwork.delete(url);
        }
      }
    });
  }
}

function prepareCanvas(frame) {
  [senderCanvas.width, senderCanvas.height] = sizes[selection.sender];
  frame.ready = true;
}

// Progress labels on each native sender are captured at ten-percent intervals.
function drawDemo(ms) {
  if (!currentFrame.ready) return;
  const progress = Math.max(0, Math.min(1, (ms - sendAt) / (openAt - sendAt)));
  const percent = Math.floor(progress * 10) * 10;
  const phase = ms < sendAt ? 'select' : ms < openAt ? 'sending' : 'opened';
  demo.dataset.phase = phase;
  demo.style.setProperty('--travel', (progress * 64 + 18) + '%');
  demo.style.setProperty('--visible', Math.min(1, progress * 8, (1 - progress) * 8));
  demo.style.setProperty('--amount', percent + '%');
  document.getElementById('received').textContent = percent + '%';
  if (selection.sender === 'mac') macScreen(currentFrame, ms, percent);
  else phoneScreen(currentFrame, ms, percent);
}

// Each demo pauses independently off screen. Manual selection repeats one scene.
class DemoPlayer {
  constructor(section, count, duration, render, ready = () => true) {
    this.count = count;
    this.duration = duration;
    this.render = render;
    this.ready = ready;
    this.index = 0;
    this.elapsed = autoMotion ? 0 : duration;
    this.playing = autoMotion;
    this.playAll = true;
    this.playback = section.querySelector('.playback');
    this.cycle = section.querySelector('.cycle');
    this.tick = this.tick.bind(this);
    this.playback.onclick = () => {
      this.playing = !this.playing;
      this.sync();
    };
    this.cycle.onclick = () => {
      this.playAll = !this.playAll;
      if (this.playAll) this.playing = true;
      this.sync();
    };
    document.getElementById('language').addEventListener('click', () => {
      this.render(this.index, this.elapsed, true);
      this.sync();
    });
    document.addEventListener('visibilitychange', () => this.sync());
    new IntersectionObserver(([entry]) => {
      this.visible = entry.isIntersecting;
      this.sync();
    }).observe(section.querySelector('.demo-window'));
    this.render(this.index, this.elapsed, true);
    this.sync();
  }

  choose(index) {
    this.index = index;
    this.playAll = false;
    this.playing = autoMotion || this.playing;
    this.elapsed = this.playing ? 0 : this.duration;
    this.render(index, this.elapsed, true);
    this.sync();
  }

  sync() {
    cancelAnimationFrame(this.animation);
    const en = document.documentElement.lang === 'en';
    this.playback.textContent = this.playing ? (en ? 'Pause' : '暂停') : (en ? 'Play' : '播放');
    this.cycle.setAttribute('aria-pressed', String(this.playAll));
    this.lastTime = 0;
    if (this.playing && this.visible && !document.hidden) {
      if (this.elapsed >= this.duration) this.elapsed = 0;
      this.animation = requestAnimationFrame(this.tick);
    }
  }

  tick(now) {
    this.animation = requestAnimationFrame(this.tick);
    if (!this.ready()) {
      this.lastTime = 0;
      return;
    }
    if (this.lastTime && now - this.lastTime < 32) return;
    if (this.lastTime) this.elapsed += now - this.lastTime;
    this.lastTime = now;
    const restart = this.elapsed >= this.duration;
    if (restart) {
      this.elapsed = 0;
      if (this.playAll) this.index = (this.index + 1) % this.count;
    }
    this.render(this.index, this.elapsed, restart);
  }
}

const sharing = new DemoPlayer(document.querySelector('#demo'), playlist.length, 7600, (index, ms, reset) => {
  if (reset) showScene(...playlist[index]);
  if (reset || ms < openAt + 960 || demo.dataset.phase !== 'opened') drawDemo(ms);
}, () => currentFrame.ready);
for (const button of controls) {
  button.onclick = () => {
    const next = { ...selection, ...button.dataset };
    const index = playlist.findIndex(([sender, kind, source]) =>
      sender === next.sender && kind === next.kind && (!source || source === next.source));
    sharing.choose(index);
  };
}

const requestedDevice = new URLSearchParams(location.search).get('device');
const firstPhoto = playlist.findIndex(([sender, kind]) => sender === requestedDevice && kind === 'photo');
if (firstPhoto >= 0) sharing.choose(firstPhoto);
