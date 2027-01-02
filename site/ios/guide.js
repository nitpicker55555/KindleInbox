// Feed the same language switcher used by the rest of the site.
for (const element of document.querySelectorAll('[data-ios]')) {
  const key = element.dataset.ios;
  element.textContent = iosZh[key];
  element.dataset.en = iosEn[key];
}

function updateMetadata() {
  const copy = document.documentElement.lang === 'en' ? iosEn : iosZh;
  document.title = copy.title;
  document.querySelector('meta[name="description"]').content = copy.intro;
  document.querySelector('.scribe img').alt = copy.recent;
}
new MutationObserver(updateMetadata).observe(document.documentElement, {
  attributes: true, attributeFilter: ['lang'],
});
updateMetadata();
