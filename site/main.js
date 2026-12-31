const root = document.documentElement;
const language = document.querySelector('#language');
const theme = document.querySelector('#theme');
const labels = Array.from(document.querySelectorAll('[data-en]'));
const chinese = labels.map(item => item.innerHTML);
const galleries = document.querySelectorAll('.gallery');
let preferred = navigator.language.startsWith('zh') ? 'zh' : 'en';
try { preferred = localStorage.getItem('fv-lang') || preferred; } catch {}

function translate(lang) {
  const en = lang === 'en';
  root.lang = en ? 'en' : 'zh-CN';
  language.textContent = en ? '中' : 'EN';
  theme.setAttribute('aria-label', en ? 'Switch theme' : '切换主题');
  labels.forEach((item, index) => {
    if (en) item.textContent = item.dataset.en;
    else item.innerHTML = chinese[index];
  });
  for (const item of document.querySelectorAll('[data-label]')) {
    item.dataset.zhLabel ||= item.getAttribute('aria-label');
    item.setAttribute('aria-label', en ? item.dataset.label : item.dataset.zhLabel);
  }
  for (const gallery of galleries) {
    gallery.querySelector('.scribe img').alt = gallery.querySelector('[aria-pressed=true] strong').textContent;
  }
}
translate(preferred);
language.onclick = () => {
  const lang = root.lang === 'en' ? 'zh' : 'en';
  translate(lang);
  try { localStorage.setItem('fv-lang', lang); } catch {}
};
theme.onclick = () => {
  root.dataset.theme = root.dataset.theme === 'dark' ? 'light' : 'dark';
  try { localStorage.setItem('fv-theme', root.dataset.theme); } catch {}
};

for (const gallery of galleries) {
  const preview = gallery.querySelector('.scribe img');
  const choices = gallery.querySelectorAll('[data-image]');
  for (const choice of choices) {
    choice.onclick = () => {
      for (const option of choices) option.setAttribute('aria-pressed', String(option === choice));
      preview.src = choice.dataset.image;
      preview.alt = choice.querySelector('strong').textContent;
      if (matchMedia('(max-width:810px)').matches && preview.getBoundingClientRect().top < 0) {
        preview.parentElement.scrollIntoView({ block: 'start' });
      }
    };
  }
}

const viewer = document.getElementById('preview');
if (viewer && typeof viewer.showModal === 'function') {
  const shots = Array.from(document.querySelectorAll('.screens a'));
  let index = 0;
  function openShot(position) {
    index = (position + shots.length) % shots.length;
    viewer.querySelector('img').src = shots[index].href;
    viewer.querySelector('strong').textContent = shots[index].textContent.trim();
  }
  for (const link of document.querySelectorAll('[data-preview]')) {
    link.onclick = event => {
      if (event.metaKey || event.ctrlKey || event.shiftKey) return;
      event.preventDefault();
      openShot(shots.findIndex(shot => shot.dataset.preview === link.dataset.preview));
      viewer.showModal();
    };
  }
  document.getElementById('close').onclick = () => viewer.close();
  document.getElementById('back').onclick = () => openShot(index - 1);
  document.getElementById('forward').onclick = () => openShot(index + 1);
  viewer.onclick = event => { if (event.target === viewer) viewer.close(); };
  viewer.onkeydown = event => {
    if (event.key === 'ArrowRight') openShot(index + 1);
    if (event.key === 'ArrowLeft') openShot(index - 1);
  };
}

for (const button of document.querySelectorAll('[data-copy]')) {
  button.onclick = async () => {
    const code = document.getElementById(button.dataset.copy);
    try {
      await navigator.clipboard.writeText(code.textContent);
      button.textContent = root.lang === 'en' ? 'Copied' : '已复制';
    } catch {
      const range = document.createRange();
      range.selectNodeContents(code);
      getSelection().removeAllRanges();
      getSelection().addRange(range);
      button.textContent = root.lang === 'en' ? 'Press ⌘C' : '按 ⌘C 复制';
    }
  };
}
