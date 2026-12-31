(function(kind, identifier) {
// Only extract the requested article, never the site's surrounding feed.
if (document.readyState === 'loading') return null;
const text = (root, selector) => root.querySelector(selector)?.innerText.trim() || '';
const meta = property => document.querySelector('meta[property="' + property + '"]')?.content || '';
let root, title, author, date;
if (kind === 'wechat') {
    root = document.querySelector('#js_content');
    title = text(document, '#activity-name') || meta('og:title');
    author = text(document, '#js_name') || meta('og:article:author');
    date = text(document, '#publish_time');
} else {
    // A single answer page also contains suggested answers to the same question.
    // The numeric IDs exceed Number.MAX_SAFE_INTEGER. Compare their strings.
    const answer = kind === 'answer';
    const item = answer ? document.querySelector('.AnswerItem[name="' + identifier + '"], .AnswerItem[data-id="' + identifier + '"]') : document;
    if (!item) return null;
    root = item.querySelector(answer ? '.RichContent-inner .RichText, .RichContent-inner, .RichText' : '.Post-RichText, .Post-RichTextContainer .RichText');
    title = text(document, answer ? '.QuestionHeader-title' : '.Post-Title') || meta('og:title');
    author = item.querySelector('.AuthorInfo meta[itemprop="name"]')?.content || text(item, '.AuthorInfo-name');
    date = item.querySelector('meta[itemprop="dateCreated"], meta[itemprop="datePublished"]')?.content ||
        text(item, '.ContentItem-time, .Post-time').split('\n')[0];
}
if (!root || !title || (!root.textContent.trim() && !root.querySelector('img'))) return null;
if (date && !isNaN(Date.parse(date))) date = new Date(date).toLocaleDateString('zh-CN');

// Build a fresh document with only article text and semantic formatting. The
// original CSS can hide the entire article until JavaScript has run.
const doc = document.implementation.createHTMLDocument(title);
doc.head.insertAdjacentHTML('afterbegin', '<meta charset="utf-8">');
const style = doc.createElement('style');
style.textContent = [
    'body{font:19px/1.72 serif;color:#111;background:#fff;overflow-wrap:break-word}',
    'h1,h2,h3,h4{line-height:1.4;margin:1.1em 0 .55em}h1{font-size:1.45em;margin-top:0}',
    'h2{font-size:1.24em}h3{font-size:1.12em}p,pre,figure{margin:.7em 0}',
    'header,figcaption{font:15px/1.5 sans-serif;color:#555;margin-bottom:1.4em}',
    'blockquote{border-left:3px solid #777;padding-left:.9em;margin:1em 0}',
    'pre{font-size:16px;white-space:pre-wrap}img{display:block;max-width:100%;height:auto;margin:.6em auto}',
    'table{border-collapse:collapse}th,td{border:1px solid #999;padding:.25em}'
].join('\n');
doc.head.append(style);
const header = doc.createElement('h1');
header.textContent = title;
const byline = doc.createElement('header');
byline.textContent = [author, kind === 'wechat' ? '微信公众号' : '知乎', date].filter(Boolean).join(' · ');
doc.body.append(header, byline);

const images = [];
const keep = new Set('p h1 h2 h3 h4 h5 h6 strong b i em u s sub sup blockquote ol ul li pre code figure figcaption table thead tbody tr th td br hr'.split(' '));
function copy(node, parent) {
    if (node.nodeType === Node.TEXT_NODE) {
        parent.append(node.data);
        return;
    }
    if (node.nodeType !== Node.ELEMENT_NODE || (node.style.display === 'none' && node.localName !== 'img') || node.matches(
        'script,style,noscript,iframe,object,form,button,svg,nav,footer,mp-common-profile,mp-ad,mp-ads,' +
        '[hidden],.RichText-ADLinkCard,.ContentItem-actions,.Reward,.js_ad_link')) return;
    const tag = node.localName;
    if (tag === 'img') {
        const source = node.dataset.original || node.dataset.actualsrc || node.dataset.src || node.currentSrc || node.src;
        if (!source || (node.width && node.width < 24)) return;
        let url;
        try { url = new URL(source, location.href); } catch { return; }
        if (url.protocol === 'http:') url.protocol = 'https:';
        if (url.protocol !== 'https:') return;
        images.push(url.href);
        parent.append(doc.createElement('img'));
        return;
    }
    if (kind === 'wechat' && ['section', 'p'].includes(tag)) {
        const label = node.textContent.replace(/\s/g, '');
        if (/^(?:点击下方卡片[，,]?关注.{0,35}公众号|求(?:点赞|分享|喜欢|在看)|点赞分享在看|END)$/.test(label)) return;
    }
    const block = tag === 'section' || tag === 'div';
    const output = block || keep.has(tag) ? doc.createElement(block ? 'div' : tag) : parent;
    for (const child of node.childNodes) copy(child, output);
    if (output !== parent && (output.textContent.trim() || output.querySelector('img,hr') || tag === 'br' || tag === 'hr')) {
        parent.append(output);
    }
}
const content = doc.createDocumentFragment();
for (const child of root.childNodes) copy(child, content);
if (!images.length && !content.textContent.trim()) return null;
const textLength = content.textContent.trim().length;
doc.body.append(content);
// Bare img tags are produced only by copy(). The sender replaces each with a local data URL.
const html = '<!doctype html>' + doc.documentElement.outerHTML;
return {title, textLength, images, sections: html.split('<img>')};
})
