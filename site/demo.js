// Each device handles links differently. Keep the caption, menu, and received format together.
const demo = document.querySelector('.demo-window');
const controls = document.querySelectorAll('#demo button[data-sender], #demo button[data-kind], #demo button[data-source]');
const websites = document.querySelector('.web-sources');
const arrival = demo.querySelector('.arrival');
const original = demo.querySelector('.origin-art');
const autoMotion = matchMedia('(prefers-reduced-motion: no-preference)').matches;
const devices = {
  ios: ['iOS', '共享', 'Share'],
  android: ['Android', '分享', 'Share'],
  mac: ['Mac', '快速操作', 'Quick Actions']
};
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
    photo: ['在访达选中图片，点「快速操作 → 发送到 Kindle」。', 'Select a picture in Finder and run Quick Actions → Send to Kindle.'],
    pdf: ['选中 PDF，使用访达快速操作，或按自己设置的快捷键发送。', 'Send the selected PDF with a Finder Quick Action or your assigned shortcut.'],
    web: ['先将网页存为独立 HTML，再用访达快速操作发送，保留网页格式。', 'Save a self-contained HTML file and send it from Finder to keep its web format.']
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
  demo.querySelector('.origin b').textContent = devices[sender][0] + ' · ' + label + (lang ? en : zh);
  demo.querySelector('.menu-name').textContent = devices[sender][1 + lang];
  const webTitle = {ios: 'Safari', android: source === 'zhihu' ? 'zhihu.com' : 'mp.weixin.qq.com', mac: filename + '.html'};
  demo.querySelector('.file-name').textContent = kind === 'web' ? webTitle[sender] : filename;
  demo.querySelector('.journey span').textContent = kind === 'web' && sender === 'ios' ? 'PDF' : format;
  document.querySelector('#demo-caption').textContent = steps[sender][kind][lang];
  const [sentImage, receivedImage] = previews[key];
  if (original.getAttribute('src') !== sentImage) original.src = sentImage;
  if (arrival.getAttribute('src') !== receivedImage) arrival.src = receivedImage;
  arrival.alt = filename;
}

// Keep the sender and receiver on a shared clock, including after pause or tab changes.
function drawDemo(ms) {
  const reveal = Math.max(0, Math.min(1, (ms - 350) / 450));
  demo.style.setProperty('--slide', (1 - reveal) ** 2 * 110 + '%');
  demo.style.setProperty('--pop', 1 - (1 - reveal) ** 2);
  const progress = Math.max(0, Math.min(1, (ms - 1650) / 1940));
  demo.dataset.phase = ms < 1650 ? 'select' : ms < 3600 ? 'sending' : 'opened';
  const touch = Math.max(0, 1 - Math.abs(ms - 1370) / 420);
  demo.style.setProperty('--touch', touch);
  demo.style.setProperty('--tap', 1.5 - touch * 0.7);
  demo.style.setProperty('--travel', (progress * 64 + 18) + '%');
  demo.style.setProperty('--visible', Math.min(1, progress * 8, (1 - progress) * 8));
  const amount = Math.round(progress * 100) + '%';
  if (demo.style.getPropertyValue('--amount') !== amount) {
    demo.style.setProperty('--amount', amount);
    document.querySelector('#sent').textContent = amount;
    document.querySelector('#received').textContent = amount;
  }
}

// Each demo pauses independently off screen. Manual selection repeats one scene.
class DemoPlayer {
  constructor(section, count, duration, render) {
    this.count = count;
    this.duration = duration;
    this.render = render;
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

const sharing = new DemoPlayer(document.querySelector('#demo'), playlist.length, 6000, (index, ms, reset) => {
  if (reset) showScene(...playlist[index]);
  if (reset || ms < 3600 || demo.dataset.phase !== 'opened') drawDemo(ms);
});
for (const button of controls) {
  button.onclick = () => {
    const next = { ...selection, ...button.dataset };
    const index = playlist.findIndex(([sender, kind, source]) =>
      sender === next.sender && kind === next.kind && (!source || source === next.source));
    sharing.choose(index);
  };
}
