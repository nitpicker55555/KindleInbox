package fun.puzhen.paperinbox;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.webkit.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Offline pagination for HTML originals already in the inbox. Only the reader
 * receives touch events. Each column becomes an ordinary annotatable page. */
final class HtmlPages extends WebView {
    // Fixed dimensions keep page numbers and pen coordinates stable on rotation.
    private static final int SCALE = 3;
    static final int WIDTH = 600 * SCALE;
    static final int HEIGHT = 800 * SCALE;
    private static final String SOURCE = "https://document.invalid/index.html";
    // The WebView shipped with VeraDroid uses Chromium 52's prefixed columns.
    private static final String STYLE = "<style id='inbox-pagination'>"
        + "*{animation:none!important;transition:none!important}"
        + "html,body{margin:0!important;padding:0!important;min-width:0!important;max-width:none!important;"
        + "width:100vw!important;height:100vh!important;background:white!important;color:black!important}"
        + "body{display:block!important;-webkit-column-width:100vw;-webkit-column-gap:0;-webkit-column-fill:auto;"
        + "column-width:100vw;column-gap:0;column-fill:auto;overflow-wrap:break-word;"
        + "padding:14px 0!important;box-sizing:border-box}"
        + "body>*{margin-left:32px!important;margin-right:32px!important;max-width:calc(100vw - 64px)!important}"
        + "nav,script{display:none!important}.page{padding:0!important;display:block!important}"
        + "h1,h2,h3,h4{-webkit-column-break-after:avoid;break-after:avoid}"
        + "figure,tr,svg,img{-webkit-column-break-inside:avoid;break-inside:avoid}"
        + "table,img,svg,video{min-width:0!important;max-width:100%!important;max-height:94vh!important}"
        + "table{width:100%!important;table-layout:fixed}th,td{white-space:normal!important;word-wrap:break-word}"
        + "pre,pre code{white-space:pre-wrap!important;word-break:break-all}"
        + ".scroll,pre{overflow:visible!important}</style>";
    interface Result { void ready(Bitmap bitmap, int page, int count); }
    private final String recovery, extraction;
    private Result result;
    private int requested, pages, generation, rasterScale;
    // At most one extra page. A recycled display buffer can also be the previous page.
    private Bitmap spare;
    private int prepared = -1, capturing = -1;
    private boolean loaded, failed, closed;

    static boolean supports(File file) {
        return file != null && file.getName().toLowerCase(Locale.US).matches(".*[.]html?");
    }

    private String script(String name) {
        StringBuilder result = new StringBuilder();
        try (BufferedReader input = new BufferedReader(new InputStreamReader(getContext().getAssets().open(name), StandardCharsets.UTF_8))) {
            String line;
            while ((line = input.readLine()) != null) result.append(line).append('\n');
        } catch (IOException e) { throw new IllegalStateException(e); }
        return result.toString();
    }

    HtmlPages(Context context, File file, int zoom) {
        super(context);
        recovery = script("recover-wechat.js");
        extraction = script("page-text.js");
        setHorizontalScrollBarEnabled(false);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setFocusable(false);
        setInitialScale(SCALE * 100);
        WebSettings settings = getSettings();
        settings.setTextZoom(zoom);
        settings.setJavaScriptEnabled(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setBlockNetworkLoads(true);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (request.isForMainFrame() && SOURCE.equals(request.getUrl().toString())) {
                    try {
                        InputStream css = new ByteArrayInputStream(STYLE.getBytes(StandardCharsets.UTF_8));
                        InputStream document = new SequenceInputStream(new FileInputStream(file), css);
                        // The document cannot run scripts, load subframes or access a network. Only
                        // reader-owned evaluateJavascript calls inspect the offline layout.
                        String policy = "default-src 'none'; img-src data:; style-src 'unsafe-inline'; font-src data:; "
                            + "script-src 'none'; object-src 'none'; frame-src 'none'; form-action 'none'; base-uri 'none'";
                        return new WebResourceResponse("text/html", "UTF-8", 200, "OK",
                            java.util.Collections.singletonMap("Content-Security-Policy", policy), document);
                    } catch (IOException ignored) { }
                }
                return new WebResourceResponse("text/plain", "UTF-8", null);
            }

            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return true;
            }

            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) fail();
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (closed || failed || loaded || !SOURCE.equals(url)) return;
                loaded = true;
                settings.setJavaScriptEnabled(true);
                evaluateJavascript(recovery, ignored -> { if (!closed && result != null) afterLayout(); });
            }
        });
    }

    void load(int index, int zoom, int width, int height, Result callback) {
        if (rasterScale == 0) rasterScale = Math.max(1, Math.min(WIDTH / 3, Math.min(width / 3, height / 4)));
        if (zoom != getSettings().getTextZoom()) trim();
        requested = index;
        result = callback;
        if (!loaded) {
            failed = false;
            loadUrl(SOURCE);
        } else if (zoom != getSettings().getTextZoom()) {
            // Read the anchor only when changing size. Turning a page needs no DOM traversal.
            evaluateJavascript(extraction + "(" + index + ",true)", ignored -> {
                if (closed) return;
                getSettings().setTextZoom(zoom);
                whenRendered(() -> restoreAnchor(index));
            });
        } else {
            showColumn();
        }
    }

    private void restoreAnchor(int index) {
        evaluateJavascript("(function(){var a=window.inboxAnchor, b=document.body.getBoundingClientRect();"
            + "return a ? Math.floor((a.getBoundingClientRect().left-b.left)/b.width) : -1;})()",
            value -> {
                if (closed) return;
                try {
                    int anchor = Integer.parseInt(value);
                    if (anchor >= 0 && index > 0) requested = anchor;
                } catch (NumberFormatException ignored) { }
                afterLayout();
            });
    }

    void readText(int index, ValueCallback<String> ready) {
        evaluateJavascript(extraction + "(" + index + ")", ready);
    }

    private void afterLayout() {
        whenRendered(() -> {
            pages = Math.max(1, Math.round((float) computeHorizontalScrollRange() / getWidth()));
            showColumn();
        });
    }

    private void showColumn() {
        int index = Math.min(requested, pages - 1);
        if (prepared == index) {
            Bitmap bitmap = spare;
            spare = null;
            prepared = -1;
            deliver(bitmap, index);
        } else if (capturing != index) {
            capture(index);
        }
    }

    private void whenRendered(Runnable action) {
        int token = generation;
        postVisualStateCallback(token, new VisualStateCallback() {
            @Override public void onComplete(long id) {
                if (!closed && generation == token) action.run();
            }
        });
    }

    void prepare(int index) {
        if (closed || result != null || index < 0 || index >= pages || prepared == index || capturing == index
                || PdfPages.limited()) return;
        capture(index);
    }

    void offerBuffer(Bitmap bitmap, int index, int zoom) {
        if (closed || spare != null || capturing >= 0 || zoom != getSettings().getTextZoom() || PdfPages.limited()) return;
        spare = bitmap;
        prepared = index;
    }

    void trim() {
        if (result == null) {
            generation++;
            capturing = -1;
        }
        prepared = -1;
        spare = null;
    }

    private void capture(int index) {
        // If a turn overtakes a speculative capture, only the latest scroll may publish a bitmap.
        generation++;
        capturing = index;
        prepared = -1;
        scrollTo(index * getWidth(), 0);
        whenRendered(() -> {
            capturing = -1;
            Bitmap bitmap = spare;
            spare = null;
            prepared = -1;
            try {
                if (bitmap == null) {
                    bitmap = Bitmap.createBitmap(3 * rasterScale, 4 * rasterScale, Bitmap.Config.RGB_565);
                }
                bitmap.eraseColor(android.graphics.Color.WHITE);
                Canvas canvas = new Canvas(bitmap);
                canvas.scale((float) bitmap.getWidth() / getWidth(), (float) bitmap.getHeight() / getHeight());
                canvas.translate(-getScrollX(), 0);
                draw(canvas);
            } catch (OutOfMemoryError pressure) {
                PdfPages.trim();
                if (result != null) fail();
                return;
            }
            if (result != null) deliver(bitmap, index);
            else {
                spare = bitmap;
                prepared = index;
            }
        });
    }

    private void deliver(Bitmap bitmap, int index) {
        Result callback = result;
        result = null;
        callback.ready(bitmap, index, pages);
    }

    private void fail() {
        failed = true;
        if (result != null) deliver(null, 0);
    }

    void close() {
        closed = true;
        spare = null;
        result = null;
        if (getParent() != null) ((android.view.ViewGroup) getParent()).removeView(this);
        destroy();
    }
}
