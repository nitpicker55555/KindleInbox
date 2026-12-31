// Use the same 1440 × 1920 page for the Scribe and the magnified view.
const readingSection = document.querySelector('#read');
const readButtons = Array.from(readingSection.querySelectorAll('[data-tool]'));
const screenCtx = readingSection.querySelector('.receiver canvas').getContext('2d');
screenCtx.imageSmoothingQuality = 'high';
const pageCanvas = document.createElement('canvas');
pageCanvas.width = 1440;
pageCanvas.height = 1920;
const pageCtx = pageCanvas.getContext('2d');
const lens = readingSection.querySelector('.detail canvas').getContext('2d');
const instruction = readingSection.querySelector('.detail p');
const readingNotes = [
  ['在翻页模式下长按 PDF 或网页中的文字，拖动选区，松手后点「保存」。扫描页可以框选截图。', 'In reading mode, hold and drag over text in a PDF or article. Release and tap Save. You can also select an area on a scanned page.'],
  ['点已有标注，写下注释。回到收件箱的「标注」，按网站或设备查看原文和注释，点一下跳回原页。', 'Tap a highlight to add a comment. The Highlights tab groups passages and comments by site or device. Tap an entry to return to the page.'],
  ['展开侧栏，选择四档笔宽，随时撤销。适配机型支持低延迟书写和笔侧键擦除。笔迹按页自动保存，也可以导出带批注的 PNG。', 'Choose from four pen widths and undo strokes in the collapsible toolbar. Supported pens offer low-latency writing and a side-button eraser. Ink saves per page and can be exported as a PNG.']
];
const inkExample = new Image();
inkExample.src = 'reader.png?v=5f20a44468';
const paper = new Image();
const editor = new Image();
const notes = new Image();
const library = new Image();
const scribeBody = new Image();
paper.src = 'demo/page.webp?v=9adeb60727';
editor.src = 'quote.png?v=de886de33a';
notes.src = 'marks.png?v=1406b8c1a7';
library.src = 'inbox.png?v=57e9b149f5';
scribeBody.src = 'scribe.webp?v=f9593ad700';

function magnify(x, y, width, zh, en, height = width / 2) {
  lens.drawImage(pageCanvas, x, y, width, height, 0, 0, lens.canvas.width, lens.canvas.height);
  const label = document.documentElement.lang === 'en' ? en : zh;
  if (instruction.textContent !== label) instruction.textContent = label;
}

function pointer(x, y) {
  pageCtx.beginPath();
  pageCtx.arc(x, y, 28, 0, 2 * Math.PI);
  pageCtx.fillStyle = '#7045bb8f';
  pageCtx.fill();
  pageCtx.strokeStyle = '#684297';
  pageCtx.lineWidth = 4;
  pageCtx.stroke();
}

function highlightText(x, width, comment = false) {
  pageCtx.fillStyle = '#00000035';
  pageCtx.fillRect(x, 402, width, 50);
  pageCtx.strokeStyle = 'black';
  pageCtx.lineWidth = 3;
  pageCtx.strokeRect(x, 402, width, 50);
  if (comment) {
    pageCtx.beginPath();
    pageCtx.arc(x + width - 9, 411, 9, 0, Math.PI * 2);
    pageCtx.fillStyle = 'black';
    pageCtx.fill();
  }
}

function markDialog(edit, text = '') {
  pageCtx.fillStyle = '#0009';
  pageCtx.fillRect(0, 0, 1440, 1920);
  pageCtx.drawImage(editor, 200, 713, 1004, 470, 200, 713, 1004, 470);
  if (!edit) {
    pageCtx.fillStyle = 'white';
    pageCtx.fillRect(216, 742, 975, 90);
    pageCtx.fillRect(228, 1075, 175, 76);
    pageCtx.fillStyle = 'black';
    pageCtx.font = '600 41px sans-serif';
    pageCtx.fillText('新建标注  ·  第 1 页', 249, 795);
  }
  if (text) {
    pageCtx.fillStyle = 'white';
    pageCtx.fillRect(230, 928, 880, 90);
    pageCtx.fillStyle = 'black';
    pageCtx.font = '37px sans-serif';
    pageCtx.fillText(text, 249, 979);
    pageCtx.fillRect(252 + pageCtx.measureText(text).width, 945, 3, 44);
  }
}

function markScene(ms) {
  if (ms < 2850) {
    const drag = Math.min(1, Math.max(0, (ms - 1250) / 1350));
    if (drag > 0) highlightText(517, 42 * Math.ceil(drag * 11));
    else if (ms > 960) highlightText(139, 1090);
    if (ms > 380) pointer(537 + 421 * drag, 437);
    magnify(474, 319, 552, '长按原文，拖动选中一句话', 'Hold and drag across a sentence');
  } else if (ms < 4990) {
    markDialog(false);
    if (ms > 4510) pointer(1114, 1127);
    magnify(200, 713, 1004, '松手后，点「保存」', 'Release and tap Save', 470);
  } else {
    highlightText(517, 462);
    magnify(474, 319, 552, '标注留在原文上', 'The passage stays highlighted');
  }
}

function commentScene(ms) {
  highlightText(517, 462, ms >= 4650);
  if (ms < 1020) {
    if (ms > 520) pointer(790, 433);
    magnify(474, 319, 552, '点一下已有的标注', 'Tap a highlighted passage');
  } else if (ms < 4650) {
    const count = Math.max(0, Math.floor((ms - 1450) / 205));
    markDialog(true, '明天早起，带相机去看看。'.slice(0, count));
    if (ms > 4250) pointer(1114, 1127);
    magnify(200, 713, 1004, '写下注释，点「保存」', 'Type a comment and tap Save', 470);
  } else if (ms < 5270) {
    if (ms > 4930) pointer(140, 1870);
    magnify(0, 1512, 816, '回到收件箱', 'Return to the inbox');
  } else if (ms < 6070) {
    pageCtx.drawImage(library, 0, 0);
    if (ms > 5660) pointer(720, 292);
    magnify(308, 88, 824, '打开「标注」', 'Open Highlights');
  } else {
    pageCtx.drawImage(notes, 0, 0);
    magnify(32, 1100, 840, '按来源重读原文和注释', 'Revisit the passage and comment by source');
  }
}

// Pen strokes follow the sample article, in page coordinates.
const strokes = [
  [[139,946],[184,941],[290,940],[414,945],[478,943],[518,938]],
  [[853,979],[832,969],[802,965],[761,968],[719,979],[690,996],[682,1013],[694,1039],[734,1057],[781,1061],[826,1053],[856,1038],[873,1019],[868,993],[846,977]],
  [[801,955],[841,911],[876,890],[940,883]], [[909,863],[941,883],[915,905]],
  [[961,861],[1002,857],[1040,854]], [[972,875],[970,940]], [[972,877],[1030,871],[1029,933],[1016,925]],
  [[1000,859],[999,912]], [[977,895],[1029,891]], [[956,916],[1001,912],[1046,909]],
  [[1060,853],[1070,864]], [[1053,887],[1069,883],[1067,928],[1084,910]],
  [[1085,863],[1134,858]], [[1109,844],[1108,876]], [[1082,881],[1140,874],[1132,886]],
  [[1087,887],[1096,895]], [[1082,896],[1089,903]], [[1117,883],[1112,909],[1102,925],[1081,940]],
  [[1080,916],[1142,909]], [[1114,916],[1135,933]]
];

function writeInk(ms) {
  // Switch to the pen and its standard width using the real toolbar states.
  pageCtx.drawImage(inkExample, 1288, 519, 132, 180, 1288, 519, 132, 180);
  if (ms >= 1320) pageCtx.drawImage(inkExample, 1288, 851, 132, 148, 1288, 851, 132, 148);
  if (ms >= 2910) pageCtx.drawImage(inkExample, 1288, 1330, 132, 49, 1288, 1330, 132, 49);
  const progress = Math.max(0, (ms - 2000) / 4050);
  pageCtx.strokeStyle = '#111';
  pageCtx.lineJoin = 'round';
  pageCtx.lineCap = 'round';
  pageCtx.lineWidth = 4;
  let time = progress * 100;
  for (const [index, points] of strokes.entries()) {
    const weight = [16, 20, 8, 4][index] || 3;
    if (time <= 0) break;
    const distance = Math.min(1, time / weight) * (points.length - 1);
    pageCtx.beginPath();
    pageCtx.moveTo(...points[0]);
    let x, y;
    for (let i = 1; i <= Math.ceil(distance); i++) {
      const fraction = Math.min(1, distance - i + 1);
      x = points[i-1][0] + (points[i][0] - points[i-1][0]) * fraction;
      y = points[i-1][1] + (points[i][1] - points[i-1][1]) * fraction;
      pageCtx.lineTo(x, y);
    }
    pageCtx.stroke();
    time -= weight;
    if (time <= 0) {
      pageCtx.save();
      pageCtx.translate(x, y);
      pageCtx.rotate(.62);
      pageCtx.drawImage(scribeBody, 1346, 122, 79, 1493, -25, -942, 50, 944);
      pageCtx.restore();
    }
  }
}

function inkScene(ms) {
  if (ms >= 680) writeInk(ms);
  if (ms < 1850) {
    if (ms > 290 && ms < 760) pointer(1350, 657);
    if (ms > 1000 && ms < 1490) pointer(1350, 964);
    magnify(399, 498, 1040, '点「手写」，选好笔宽', 'Choose the pen and its width');
  } else if (ms < 3110) {
    magnify(77, 740, 674, '在标题下画一条线', 'Underline the heading');
  } else if (ms < 6140) {
    magnify(576, 778, 658, '圈出关键词，在旁边写下「再读」', 'Circle a phrase and write a margin note');
  } else {
    magnify(66, 690, 1152, '笔迹自动保存在这一页', 'Ink saves automatically on this page');
  }
}

const scenes = [markScene, commentScene, inkScene];
const readerFrame = readingSection.querySelector('.scribe');
let ready = false;
let previousFrame;
const reading = new DemoPlayer(readingSection, scenes.length, 8300, (index, ms, reset) => {
  if (reset) {
    const active = readButtons[index];
    for (const button of readButtons) button.setAttribute('aria-pressed', String(button === active));
    readingSection.querySelector('.detail strong').textContent = active.textContent;
    readingSection.querySelector('.demo-caption').textContent = readingNotes[index][document.documentElement.lang === 'en' ? 1 : 0];
  }
  if (!ready) return;
  // The page stays still while the reader looks at the saved result.
  const complete = ms >= [4990, 6070, 6140][index];
  if (complete && previousFrame === index && !reset) return;
  previousFrame = complete ? index : null;
  readerFrame.classList.toggle('drawing', index === 2 && ms > 2000 && ms < 6140);
  pageCtx.drawImage(paper, 0, 0);
  scenes[index](ms);
  screenCtx.drawImage(pageCanvas, 0, 0, screenCtx.canvas.width, screenCtx.canvas.height);
});
readButtons.forEach((button, index) => button.onclick = () => reading.choose(index));
Promise.all([paper, editor, library, notes, scribeBody, inkExample].map(image => image.decode()))
  .then(() => {
    ready = true;
    reading.render(reading.index, reading.elapsed, true);
  }).catch(() => {
    reading.playing = false;
    reading.sync();
    readingSection.querySelector('.demo-window').hidden = true;
    for (const button of readingSection.querySelectorAll('button')) button.hidden = true;
  });
