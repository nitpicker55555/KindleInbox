"""Make arXiv's LaTeXML article self-contained for the offline Kindle WebView."""
import base64
import http.client
import re
import sys
from html import escape
from html.parser import HTMLParser
from urllib.parse import urljoin, urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener


PAPER = re.compile(r'/(?:pdf|abs|html)/((?:[0-9]{4}\.[0-9]{4,5}|[A-Za-z.-]+/[0-9]{7})(?:v[1-9][0-9]*)?)(?:\.pdf)?/?')
ORIGIN = 'https://arxiv.org'
STYLE = """
body { font: 19px/1.46 serif; word-wrap: break-word; color: black; background: white }
h1,h2,h3,h4,h5,h6 { line-height: 1.2; margin: .85em 0 .4em }
h1 { font-size: 1.55em; margin-top: .25em } h2 { font-size: 1.32em } h3,h4 { font-size: 1.15em }
p { margin: .45em 0 .85em; orphans: 2; widows: 2 }
.ltx_authors, figcaption, .ltx_bibliography, table, .ltx_note { font-size: .9em }
.ltx_author_notes, .ltx_thanks_note, .ltx_author_before, .ltx_note_outer .ltx_note_mark { display: none }
.ltx_creator + .ltx_creator:before, .ltx_author_before + .ltx_creator:before { content: ' · ' }
.ltx_font_bold, .ltx_tag_figure, .ltx_tag_table { font-weight: bold }
.ltx_font_italic, .ltx_font_slanted { font-style: italic }
span.ltx_tr, span.ltx_p { display: block } span.ltx_td + span.ltx_td:before { content: ' ' }
figure { margin: .85em 0; break-inside: auto !important; -webkit-column-break-inside: auto !important }
img { display: block; width: 100%; height: auto; object-fit: contain; margin: .5em auto }
figcaption { margin: .45em 0 1em } table { border-collapse: collapse; margin: .6em 0; line-height: 1.3 }
th,td { padding: .21em; border-bottom: 1px solid #888; vertical-align: top }
.ltx_align_center { text-align: center } pre { white-space: pre-wrap }
.ltx_equation, .ltx_equationgroup { display:block }
math { display: none } .tex { overflow-wrap: break-word }
@supports (math-style: normal) { math { display: inline math } .tex { display: none } }
"""


def paper_id(url):
    if url.hostname not in ('arxiv.org', 'www.arxiv.org', 'export.arxiv.org') or url.port not in (None, 80, 443):
        return None
    match = PAPER.fullmatch(url.path)
    return match.group(1) if match else None


class SameOrigin(HTTPRedirectHandler):
    def redirect_request(self, request, fp, code, message, headers, newurl):
        if not newurl.startswith(ORIGIN + '/'):
            raise ValueError('Unexpected arXiv redirect')
        return super().redirect_request(request, fp, code, message, headers, newurl)


def fetch(url, limit, types):
    request = Request(url, headers={'User-Agent': 'KindleInbox/1.15 (offline paper reader)'})
    with build_opener(SameOrigin).open(request, timeout=25) as response:
        mime = response.headers.get_content_type()
        if mime not in types:
            raise ValueError('Unexpected arXiv response')
        data = response.read(limit + 1)
        if not data or len(data) > limit or len(data) != int(response.headers.get('Content-Length', len(data))):
            raise ValueError('Incomplete or oversized arXiv resource')
        return data, mime, response.url


class Article(HTMLParser):
    tags = set(('h1 h2 h3 h4 h5 h6 div span section aside p b i strong em small u sub sup cite blockquote '
                'code pre ul li ol dl dt dd figure figcaption table caption thead tbody tfoot th tr td '
                'math semantics mi mn mo mtext ms mspace mrow mstyle msub msup msubsup mfrac msqrt '
                'mroot munder mover munderover mtable mtr mtd menclose mfenced').split())
    images = {'image/svg+xml', 'image/jpeg', 'image/png', 'image/gif', 'image/webp'}

    def __init__(self, url):
        super().__init__()
        self.url = url
        self.title = []
        self.parts = []
        self.active = self.complete = self.in_title = False
        self.skip = None
        self.remaining = 24 << 20
        self.embedded = {}
        self.characters = 0

    def embed(self, ref, alt):
        url = urljoin(self.url, ref)
        if not url.startswith(ORIGIN + '/html/') or '..' in urlsplit(url).path.split('/'):
            raise ValueError('External figure')
        if url not in self.embedded:
            if len(self.embedded) >= 128:
                raise ValueError('Too many figures')
            data, mime, _ = fetch(url, min(8 << 20, self.remaining), self.images)
            self.embedded[url] = 'data:' + mime + ';base64,' + base64.b64encode(data).decode('ascii')
        src = self.embedded[url]
        self.remaining -= len(src)
        if self.remaining < 0:
            raise ValueError('Article too large')
        self.parts.append(f'<img alt="{escape(alt)}" src="{src}">')

    def handle_starttag(self, tag, attributes):
        attrs = dict(attributes)
        if tag == 'article' and 'ltx_document' in attrs.get('class', '').split():
            self.active = True
        if not self.active or self.skip:
            return
        if tag in ('script', 'style', 'noscript', 'annotation', 'annotation-xml', 'iframe'):
            self.skip = tag
        elif tag in ('img', 'object'):
            self.embed(attrs.get('src') or attrs.get('data') or '', attrs.get('alt') or '')
            if tag == 'object':
                self.skip = tag
        elif tag in ('br', 'hr'):
            self.parts.append('<' + tag + '>')
        elif tag in self.tags:
            if tag == 'h1':
                self.in_title = True
            if tag == 'math':
                tex = attrs.get('alttext')
                if not tex:
                    raise ValueError('Formula without legacy fallback')
                self.parts.append('<span class="tex">' + escape(tex) + '</span>')
            keep = ('class', 'rowspan', 'colspan', 'start', 'display', 'mathvariant')
            props = ''.join(f' {key}="{escape(attrs[key])}"' for key in keep if attrs.get(key))
            self.parts.append(f'<{tag}{props}>')

    def handle_endtag(self, tag):
        if self.skip:
            if tag == self.skip:
                self.skip = None
        elif self.active:
            if tag == 'article':
                self.active, self.complete = False, True
            if tag == 'h1':
                self.in_title = False
            if tag in self.tags:
                self.parts.append(f'</{tag}>')

    def handle_data(self, text):
        if self.active and not self.skip:
            if self.in_title:
                self.title.append(text)
            self.characters += len(text.strip())
            self.parts.append(escape(text, quote=False))


def prepare(ident, folder):
    try:
        data, _, url = fetch(ORIGIN + '/html/' + ident, 12 << 20, {'text/html', 'application/xhtml+xml'})
        article = Article(url)
        article.feed(data.decode('utf-8'))
        article.close()
        title = ' '.join(''.join(article.title).split())
        if not title or not article.complete or article.characters < 500:
            raise ValueError('No full article')
    except (ValueError, OSError, http.client.HTTPException) as error:
        print('arXiv 网页或插图不可用，改发同版本 PDF。', type(error).__name__, file=sys.stderr)
        data, _, _ = fetch(ORIGIN + '/pdf/' + ident, 100 << 20, {'application/pdf'})
        if not data.startswith(b'%PDF-'):
            raise ValueError('无效的 arXiv PDF')
        path = folder / 'paper.pdf'
        path.write_bytes(data)
        return path, 'arXiv ' + ident + '.pdf'
    path = folder / 'paper.html'
    with path.open('w', encoding='utf-8') as output:
        output.write(f'<!doctype html><html><head><meta charset="utf-8"><title>{escape(title)}</title>')
        output.write(f'<style>{STYLE}</style></head><body><article>')
        output.writelines(article.parts)
        output.write(f'<p>arXiv:{ident}</p></article></body></html>')
    return path, title + ' [arXiv ' + ident + '].html'
