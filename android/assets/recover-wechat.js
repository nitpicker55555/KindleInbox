(function() {
    // Older Pad shares saved the original WeChat HTML, whose script normally reveals the article.
    var content = document.getElementById('js_content');
    var title = document.getElementById('activity-name');
    var author = document.getElementById('js_name');
    if (!content || (!title && !author) || !content.textContent.trim()) return;
    var heading = document.createElement('h1');
    heading.textContent = (title ? title.textContent : document.title).trim();
    var byline = document.createElement('header');
    byline.textContent = author ? author.textContent.trim() : '';
    var article = document.createElement('article');
    function copy(node, parent) {
        if (node.nodeType === Node.TEXT_NODE) {
            parent.appendChild(document.createTextNode(node.data));
            return;
        }
        if (node.nodeType !== Node.ELEMENT_NODE || /^(SCRIPT|STYLE|NOSCRIPT|IFRAME|FORM|BUTTON|SVG|OBJECT)$/.test(node.tagName)) return;
        if (node.tagName === 'IMG') {
            var src = node.getAttribute('src') || '';
            if (/^data:image\/(png|jpeg|gif|webp);/i.test(src)) {
                var img = document.createElement('img');
                img.src = src;
                parent.appendChild(img);
            }
            return;
        }
        var block = /^(P|H[1-6]|DIV|SECTION|STRONG|B|EM|I|UL|OL|LI|BR|PRE|CODE|BLOCKQUOTE|TABLE|TR|TH|TD)$/.test(node.tagName);
        var target = block ? document.createElement(node.localName) : parent;
        for (var child = node.firstChild; child; child = child.nextSibling) copy(child, target);
        if (block) parent.appendChild(target);
    }
    copy(content, article);
    var css = document.getElementById('inbox-pagination');
    document.documentElement.removeAttribute('style');
    document.documentElement.removeAttribute('class');
    document.head.innerHTML = '';
    var viewport = document.createElement('meta');
    viewport.name = 'viewport';
    viewport.content = 'width=600,initial-scale=' + (3 / window.devicePixelRatio);
    document.head.appendChild(viewport);
    if (css) document.head.appendChild(css);
    var style = document.createElement('style');
    style.textContent = 'body{font:19px/1.7 serif} h1{font-size:1.4em} p{margin:.65em 0}';
    document.head.appendChild(style);
    var body = document.createElement('body');
    body.appendChild(heading);
    body.appendChild(byline);
    body.appendChild(article);
    document.documentElement.replaceChild(body, document.body);
})()
