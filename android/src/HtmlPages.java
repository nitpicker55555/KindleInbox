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
    interface Result { void ready(Bitmap bitmap, int page, int count, String text); }
    private final String recovery, extraction;
    private Result result;
    private int requested;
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

    HtmlPages(Context context, File file) {
        super(context);
        recovery = script("recover-wechat.js");
        extraction = script("page-text.js");
        setHorizontalScrollBarEnabled(false);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setFocusable(false);
        setInitialScale(SCALE * 100);
        WebSettings settings = getSettings();
        settings.setTextZoom(100);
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
                        // the two reader-owned evaluateJavascript calls inspect the offline layout.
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

    void load(int index, Result callback) {
        requested = index;
        result = callback;
        if (loaded) afterLayout();
        else {
            failed = false;
            loadUrl(SOURCE);
        }
    }

    private void afterLayout() {
        whenRendered(() -> {
            int count = Math.max(1, Math.round((float) computeHorizontalScrollRange() / getWidth()));
            int index = Math.min(requested, count - 1);
            scrollTo(index * getWidth(), 0);
            whenRendered(() -> capture(index, count));
        });
    }

    private void whenRendered(Runnable action) {
        postVisualStateCallback(0, new VisualStateCallback() {
            @Override public void onComplete(long id) {
                if (!closed && result != null) action.run();
            }
        });
    }

    private void capture(int index, int count) {
        Bitmap bitmap = Bitmap.createBitmap(getWidth(), getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.translate(-getScrollX(), 0);
        draw(canvas);
        evaluateJavascript(extraction + "(" + index + ")", text -> {
            if (closed || result == null) { bitmap.recycle(); return; }
            Result callback = result;
            result = null;
            callback.ready(bitmap, index, count, text);
        });
    }

    private void fail() {
        failed = true;
        if (result != null) result.ready(null, 0, 0, null);
        result = null;
    }

    void close() {
        closed = true;
        result = null;
        if (getParent() != null) ((android.view.ViewGroup) getParent()).removeView(this);
        destroy();
    }
}
