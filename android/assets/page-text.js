(function(index, anchorOnly) {
    // WebView's innerWidth can span all columns. Use the 100vw x 100vh body
    // and the requested column, relative to the same origin as DOM ranges.
    if (anchorOnly) window.inboxAnchor = null;
    var body = document.body.getBoundingClientRect();
    var w = body.width, h = body.height, left = body.left + index * w;
    var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    var range = document.createRange(), result = [], node, previousBlock;
    function visible(rect) {
        return rect.width && rect.height && rect.right > left && rect.left < left + w &&
            rect.top < body.bottom && rect.bottom > body.top;
    }
    while ((node = walker.nextNode()) !== null) {
        var data = node.data;
        if (!data.length || /^(SCRIPT|STYLE|NOSCRIPT)$/.test(node.parentNode.tagName)) continue;
        range.selectNodeContents(node);
        if (!Array.prototype.some.call(range.getClientRects(), visible)) continue;
        var style = getComputedStyle(node.parentNode);
        if (style.visibility === 'hidden' || style.opacity === '0') continue;
        var block = node.parentNode.closest('p,div,section,li,h1,h2,h3,h4,h5,h6,pre,header,blockquote,td,th');
        var newParagraph = previousBlock !== block || (node.previousSibling && node.previousSibling.nodeName === 'BR');
        for (var i = 0; i < data.length;) {
            // A single preformatted text node can span hundreds of pages.
            if (data.length - i > 256 && i % 256 === 0) {
                range.setStart(node, i);
                range.setEnd(node, i + 256);
                if (!Array.prototype.some.call(range.getClientRects(), visible)) {
                    i += 256;
                    continue;
                }
            }
            var start = i;
            i += data.codePointAt(i) > 65535 ? 2 : 1;
            range.setStart(node, start);
            range.setEnd(node, i);
            var r = range.getBoundingClientRect();
            var wrappedSpace = !r.width && r.height && /\s/.test(data[start]) &&
                r.left >= left && r.left <= left + w && r.bottom > body.top && r.top < body.bottom;
            if (data[start] === '\n' && /^pre/.test(style.whiteSpace)) {
                newParagraph = true;
                continue;
            }
            if (!visible(r) && !wrappedSpace) continue;
            if (anchorOnly) {
                if (!/\S/.test(data[start])) continue;
                window.inboxAnchor = range.cloneRange();
                return;
            }
            if (newParagraph && result.length) result.push(null);
            newParagraph = false;
            previousBlock = block;
            result.push([data.slice(start, i), Math.round((r.left - left) / w * 10000),
                Math.round((r.top - body.top) / h * 10000), Math.round((r.right - left) / w * 10000),
                Math.round((r.bottom - body.top) / h * 10000)]);
            if (result.length >= 25000) return result;
        }
    }
    return result;
})
