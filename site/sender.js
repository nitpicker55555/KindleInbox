// Contact sheets use the same screen coordinates as the captured system UI.
const senderCanvas = document.querySelector('.sender-screen canvas');
const senderContext = senderCanvas.getContext('2d');
const senderImages = {
  mac: {
    photo: 'demo/clip-photo.webp?v=1a184edbd3', pdf: 'demo/clip-pdf.webp?v=21fd1b94ae',
    zhihu: 'demo/clip-zhihu.webp?v=367ae355ad', wechat: 'demo/clip-wechat.webp?v=fc77b25cb8',
    progress: 'demo/clip-progress.webp?v=52f9c25e31'
  },
  android: {
    photo: 'demo/android-photo.webp?v=2bda30e2d5', pdf: 'demo/android-pdf.webp?v=0135badf91',
    zhihu: 'demo/android-zhihu.webp?v=ebbc0df3d2', wechat: 'demo/android-wechat.webp?v=2d2567f459',
    progress: 'demo/android-progress.webp?v=bcd5d0f6b2'
  },
  ios: {
    photo: 'demo/ios-photo.webp?v=728612d54a', pdf: 'demo/ios-pdf.webp?v=ba0eb03957',
    zhihu: 'demo/ios-zhihu.webp?v=6e760e6bb6', wechat: 'demo/ios-wechat.webp?v=8500a258cf'
  }
};
const sizes = { ios:[585,1266], android:[540,1080], mac:[988,682] };
const keys = document.querySelector('.demo-step .keys');
const stepName = document.querySelector('.step-name');
const artwork = new Map();
function loadArtwork(path) {
  if (!artwork.has(path)) {
    const image = new Image();
    image.src = path;
    artwork.set(path, image);
  }
  return artwork.get(path);
}

function step(zh, en, shortcut = '') {
  const label = document.documentElement.lang === 'en' ? en : zh;
  if (stepName.textContent !== label) stepName.textContent = label;
  if (keys.textContent === shortcut) return;
  keys.replaceChildren();
  for (const symbol of shortcut) {
    const key = document.createElement('kbd');
    key.textContent = symbol;
    keys.append(key);
  }
}

function touch(x, y, age) {
  if (age < 0 || age > 500) return;
  const ctx = senderContext;
  const strength = Math.sin(age * Math.PI / 500);
  ctx.save();
  ctx.globalAlpha = strength;
  ctx.beginPath();
  ctx.arc(x, y, 41 - 15 * strength, 0, Math.PI * 2);
  ctx.fillStyle = '#7655c99c';
  ctx.fill();
  ctx.lineWidth = 4;
  ctx.strokeStyle = 'white';
  ctx.stroke();
  ctx.restore();
}

function spotlight(x, y, width, height) {
  const ctx = senderContext;
  ctx.beginPath();
  ctx.roundRect(x, y, width, height, 18);
  ctx.fillStyle = '#8054ee18';
  ctx.fill();
  ctx.lineWidth = 5;
  ctx.strokeStyle = '#7041c1';
  ctx.stroke();
}

function macScreen(frame, ms, percent) {
  const ctx = senderContext;
  const gradient = ctx.createLinearGradient(100, 0, 670, 682);
  gradient.addColorStop(0, '#9baee1');
  gradient.addColorStop(1, '#515483');
  ctx.fillStyle = gradient;
  ctx.fillRect(0, 0, 988, 682);
  if (ms < 1560) {
    const image = frame.original;
    const scale = Math.min(988 / image.width, 682 / image.height);
    const width = image.width * scale;
    const height = image.height * scale;
    ctx.drawImage(image, (988 - width) / 2, (682 - height) / 2, width, height);
  }
  if (ms < 1080) {
    const noun = {photo:['图片','image'], pdf:['PDF 文件','PDF'], web:['文章链接','link']}[selection.kind];
    step('复制' + noun[0], 'Copy the ' + noun[1], '⌘C');
    return;
  }
  ctx.save();
  const reveal = Math.min(1, (ms - 1080) / 420);
  ctx.globalAlpha = reveal;
  ctx.translate(494, 341);
  ctx.scale(.88 + .12 * reveal, .88 + .12 * reveal);
  ctx.translate(-458, -298);
  ctx.drawImage(frame.sheet, 0, 0);
  if (ms < 2260) {
    step('打开 ClipEasy 剪贴板历史', 'Open ClipEasy history', '⇧⌘C');
  } else if (ms < sendAt) {
    spotlight(520, 532, 141, 49);
    step('发送选中的记录', 'Send the selected item', '⌘K');
  } else {
    ctx.drawImage(frame.bars, 0, percent / 10 * 112, 896, 112, 10, 412, 896, 112);
    transferStep(percent);
  }
  ctx.restore();
}

function transferStep(percent) {
  if (percent === 100) step('Kindle 已签收并打开', 'Received and opened on Kindle');
  else step('局域网直传 · ' + percent + '%', 'Local transfer · ' + percent + '%');
}

function androidTransfer(frame, percent) {
  const ctx = senderContext;
  const column = percent === 100 ? 3 : 2;
  ctx.drawImage(frame.sheet, 540 * column, 0, 540, 1080, 0, 0, 540, 1080);
  if (percent < 100) ctx.drawImage(frame.bars, 0, percent / 10 * 152, 432, 152, 54, 526, 432, 152);
  transferStep(percent);
}

function shortcutIndicator(frame, ms, percent) {
  const ctx = senderContext;
  const running = ms >= sendAt && ms < openAt + 850;
  ctx.beginPath();
  ctx.roundRect(running ? 166 : 199, 18, running ? 253 : 187, 54, 28);
  ctx.fillStyle = 'black';
  ctx.fill();
  if (running) {
    ctx.drawImage(frame.sheet, 585 + 488, 1048, 48, 48, 178, 21, 48, 48);
    ctx.beginPath();
    if (percent === 100) {
      ctx.moveTo(371, 45);
      ctx.lineTo(382, 56);
      ctx.lineTo(402, 34);
    } else {
      ctx.arc(386, 45, 16, -Math.PI / 2, (percent / 50 - .5) * Math.PI);
    }
    ctx.lineWidth = 5;
    ctx.strokeStyle = '#b097ff';
    ctx.stroke();
  }
}

function phoneScreen(frame, ms, percent) {
  const ctx = senderContext;
  const ios = selection.sender === 'ios';
  const web = selection.kind === 'web';
  if (!ios && ms >= sendAt) {
    androidTransfer(frame, percent);
    return;
  }
  const {width, height} = senderCanvas;
  ctx.drawImage(frame.sheet, 0, 0, width, height, 0, 0, width, height);
  if (ms < 1100) {
    if (ios) {
      step('轻点底部的共享按钮', 'Tap Share at the bottom');
      touch(web ? 293 : 61, 1180, ms - 620);
    } else {
      step('点右上角的分享按钮', 'Tap Share at the top right');
      touch(500, 96, ms - 620);
    }
  } else if (ms < sendAt) {
    const iosTop = selection.kind === 'photo' ? 289 : 596;
    const top = ios ? iosTop : {photo:211, pdf:527, web:517}[selection.kind];
    const offset = (height - top) * (1 - Math.min(1, (ms - 1100) / 440)) ** 2;
    ctx.fillStyle = ios ? '#0004' : '#000b';
    ctx.fillRect(0, 0, width, height);
    if (!offset) ctx.drawImage(frame.sheet, width, 0, width, top, 0, 0, width, top);
    ctx.drawImage(frame.sheet, width, top, width, height - top, 0, top + offset, width, height - top);
    if (ios) {
      step('运行「发送到 Kindle」快捷指令', 'Run the Send to Kindle shortcut');
      if (ms > 1820) spotlight(22, 1032, 541, 81);
      touch(411, 1070, ms - 2670);
    } else {
      step('在系统分享菜单点「发送到 Kindle」', 'Choose Send to Kindle in the share sheet');
      if (ms > 1820) spotlight(108, 886, 108, 155);
      touch(163, 942, ms - 2670);
    }
  } else if (ms >= openAt) {
    step('Kindle 收到后自动打开', 'The file opens on Kindle');
  } else if (web) {
    step('快捷指令制作 PDF 并发送', 'Shortcuts makes and sends a PDF');
  } else {
    step('快捷指令正在发送文件', 'Shortcuts is sending the file');
  }
  if (ios) shortcutIndicator(frame, ms, percent);
}
