const root = document.documentElement;
const language = document.querySelector('#language');
const theme = document.querySelector('#theme');
const labels = Array.from(document.querySelectorAll('[data-en]'));
const choices = Array.from(document.querySelectorAll('[data-image]'));
const screen = document.querySelector('#screen');
const chinese = labels.map(item => item.innerHTML);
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
  screen.alt = document.querySelector('[aria-pressed=true] strong').textContent;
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
for (const choice of choices) {
  choice.onclick = () => {
    for (const option of choices) option.setAttribute('aria-pressed', String(option === choice));
    screen.src = choice.dataset.image + '.png';
    screen.alt = choice.querySelector('strong').textContent;
    if (matchMedia('(max-width:790px)').matches && screen.getBoundingClientRect().top < 0) {
      screen.parentElement.scrollIntoView({ block: 'start' });
    }
  };
}
