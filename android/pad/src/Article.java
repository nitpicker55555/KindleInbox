package fun.puzhen.papershare;

import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.util.Base64;
import android.view.ViewGroup;
import android.webkit.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** Use the site's rendered article. Never send a login page or a JavaScript loader. */
final class Article {
    static final class Failure extends IOException {
        Failure(String message) { super(message); }
    }

    static String kind(Uri uri) {
        if (uri == null || uri.getHost() == null || uri.getPath() == null || uri.getUserInfo() != null
                || uri.getPort() != -1 || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) return null;
        String host = uri.getHost().toLowerCase(Locale.ROOT), path = uri.getPath();
        if (host.equals("mp.weixin.qq.com") && (path.equals("/s") || path.startsWith("/s/"))) return "wechat";
        if (host.equals("zhuanlan.zhihu.com") && path.matches("/p/[0-9]+/?")) return "column";
        if ((host.equals("www.zhihu.com") || host.equals("zhihu.com") || host.equals("m.zhihu.com"))
                && path.matches("/(question/[0-9]+/)?answer/[0-9]+/?")) return "answer";
        return null;
    }

    private final Share screen;
    private final Uri url;
    private final String kind, site;
    private final CompletableFuture<JSONObject> result = new CompletableFuture<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private WebView browser;
    private String script;
    private int attempts;

    Article(Share screen, Uri url, String kind) {
        this.screen = screen;
        this.kind = kind;
        this.url = url.buildUpon().scheme("https").build();
        site = kind.equals("wechat") ? screen.getString(R.string.site_wechat) : screen.getString(R.string.site_zhihu);
    }

    private boolean allowed(Uri address) {
        String host = address.getHost();
        if (host == null || !"https".equals(address.getScheme()) || address.getUserInfo() != null || address.getPort() != -1) return false;
        return kind.equals("wechat") ? host.equals("mp.weixin.qq.com") : host.equals("zhihu.com") || host.endsWith(".zhihu.com");
    }

    private void open() {
        if (screen.isDestroyed() || screen.isFinishing() || result.isDone()) return;
        try {
            browser = new WebView(screen);
            WebSettings settings = browser.getSettings();
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(false);
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            settings.setDomStorageEnabled(true);
            settings.setJavaScriptEnabled(true);
            settings.setUseWideViewPort(true);
            settings.setLoadWithOverviewMode(true);
            browser.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    return request.isForMainFrame() && !allowed(request.getUrl());
                }
                @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                    if (request.isForMainFrame() && error.getErrorCode() != ERROR_UNSUPPORTED_SCHEME) {
                        result.completeExceptionally(new Failure(screen.getString(R.string.article_load_failed, site)));
                    }
                }
                @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                    result.completeExceptionally(new Failure(screen.getString(R.string.page_interrupted)));
                    return true;
                }
            });
            screen.showBrowser(browser);
            browser.loadUrl(url.toString());
            main.postDelayed(this::extract, 350);
        } catch (RuntimeException failure) {
            result.completeExceptionally(new Failure(screen.getString(R.string.webview_failed)));
        }
    }

    private void extract() {
        if (result.isDone() || browser == null) return;
        if (++attempts == 16) screen.articleStatus(screen.getString(R.string.article_waiting, site));
        String current = browser.getUrl();
        Uri address = current == null ? Uri.EMPTY : Uri.parse(current);
        if (!allowed(address) || !kind.equals(kind(address)) ||
                (!kind.equals("wechat") && !url.getLastPathSegment().equals(address.getLastPathSegment()))) {
            main.postDelayed(this::extract, 400);
            return;
        }
        browser.evaluateJavascript(script, response -> {
            if (result.isDone()) return;
            try {
                JSONObject page = new JSONObject(response);
                if (!page.getString("title").trim().isEmpty() && page.getJSONArray("sections").length() == page.getJSONArray("images").length() + 1) {
                    result.complete(page);
                    return;
                }
            } catch (JSONException ignored) { /* The site may still be preparing the article. */ }
            main.postDelayed(this::extract, 400);
        });
    }

    private JSONObject load() throws IOException {
        StringBuilder source = new StringBuilder();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(screen.getAssets().open("article.js"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) source.append(line).append('\n');
        }
        String byline = kind.equals("wechat") ? screen.getString(R.string.wechat_accounts) : site;
        String locale = screen.getResources().getConfiguration().getLocales().get(0).toLanguageTag();
        script = source + "(" + JSONObject.quote(kind) + "," + JSONObject.quote(url.getLastPathSegment())
            + "," + JSONObject.quote(byline) + "," + JSONObject.quote(locale) + ")";
        screen.articleStatus(screen.getString(R.string.article_reading, site));
        main.post(this::open);
        try {
            return result.get(40, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new Failure(screen.getString(R.string.article_unavailable, site));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        } catch (ExecutionException e) {
            throw new Failure(e.getCause().getMessage());
        } finally {
            result.cancel(false);
            main.post(() -> {
                if (browser == null) return;
                if (browser.getParent() != null) ((ViewGroup) browser.getParent()).removeView(browser);
                browser.destroy();
                browser = null;
            });
        }
    }

    String save(File file) throws IOException {
        JSONObject article = load();
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try (Writer out = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8))) {
            JSONArray images = article.getJSONArray("images"), sections = article.getJSONArray("sections");
            out.write(sections.getString(0));
            int embedded = 0;
            for (int start = 0; start < images.length(); start += 3) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                screen.articleStatus(screen.getString(R.string.article_images, start + 1, images.length()));
                List<Future<String>> batch = new ArrayList<>();
                for (int i = start; i < Math.min(start + 3, images.length()); i++) {
                    String address = images.getString(i);
                    batch.add(pool.submit(() -> image(address)));
                }
                for (int i = 0; i < batch.size(); i++) {
                    try {
                        String source = batch.get(i).get();
                        if (source != null) {
                            out.write("<img src=\"data:image/jpeg;base64," + source + "\">");
                            embedded++;
                        }
                    } catch (ExecutionException ignored) { /* Keep readable text when a CDN image is unavailable. */ }
                    out.write(sections.getString(start + i + 1));
                }
            }
            if (embedded == 0 && article.getInt("textLength") == 0) throw new Failure(screen.getString(R.string.article_image_failed, site));
            return article.getString("title").trim();
        } catch (JSONException e) {
            throw new Failure(screen.getString(R.string.article_parse_failed, site));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        } finally {
            pool.shutdownNow();
        }
    }

    private String image(String address) throws IOException {
        URL src = new URL(address);
        String host = src.getHost().toLowerCase(Locale.ROOT);
        if (!src.getProtocol().equals("https") || src.getUserInfo() != null || src.getPort() != -1
                || !(host.endsWith(".qpic.cn") || host.endsWith(".qlogo.cn") || host.endsWith(".zhimg.com"))) return null;
        HttpURLConnection http = (HttpURLConnection) src.openConnection();
        try {
            http.setInstanceFollowRedirects(false);
            http.setReadTimeout(12000);
            http.setConnectTimeout(6000);
            if (http.getResponseCode() != 200) return null;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream input = http.getInputStream()) {
                byte[] buffer = new byte[32768];
                int n;
                while ((n = input.read(buffer)) != -1) {
                    if (bytes.size() + n > 12 * 1024 * 1024 || Thread.currentThread().isInterrupted()) return null;
                    bytes.write(buffer, 0, n);
                }
            }
            byte[] original = bytes.toByteArray();
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(original, 0, original.length, opt);
            opt.inJustDecodeBounds = false;
            opt.inSampleSize = 1;
            while (Math.max(opt.outWidth, opt.outHeight) / opt.inSampleSize > 2200) opt.inSampleSize *= 2;
            Bitmap image = BitmapFactory.decodeByteArray(original, 0, original.length, opt);
            if (image == null) return null;
            try {
                bytes.reset();
                if (!image.compress(Bitmap.CompressFormat.JPEG, 86, bytes)) return null;
                return Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
            } finally { image.recycle(); }
        } finally { http.disconnect(); }
    }
}
