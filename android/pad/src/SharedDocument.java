package fun.puzhen.papershare;

import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.webkit.MimeTypeMap;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.*;
import org.json.JSONObject;

/** Snapshot a one-time share grant so retries always read the same bytes. */
final class SharedDocument implements AutoCloseable {
    private static final Pattern LINK = Pattern.compile("(?i)https?://[^\\s<>\"，。；【】]+");
    private static final Set<String> SHORT_LINKS = new HashSet<>(Arrays.asList(
        "t.cn", "t.co", "bit.ly", "tinyurl.com", "xhslink.com", "b23.tv", "v.douyin.com",
        "link.zhihu.com", "url.cn", "dwz.cn", "surl.cn", "weixin110.qq.com"));
    final File file;
    private final Share screen;
    final String id = UUID.randomUUID().toString().replace("-", "");
    private String name;
    private String mime;
    private String sourceHost;

    static List<Uri> attachments(Intent intent) {
        Set<Uri> uris = new LinkedHashSet<>();
        if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
            ArrayList<Uri> streams = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (streams != null) uris.addAll(streams);
        } else {
            Uri stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (stream != null) uris.add(stream);
        }
        ClipData clip = intent.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri != null) uris.add(uri);
            }
        }
        return new ArrayList<>(uris);
    }

    SharedDocument(Share screen) throws IOException {
        this.screen = screen;
        file = File.createTempFile("share-", ".tmp", screen.getCacheDir());
    }

    void read(ContentResolver resolver, Uri uri, Intent intent) throws IOException {
        if (uri == null) {
            CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            String html = intent.getStringExtra(Intent.EXTRA_HTML_TEXT);
            if (text == null && intent.getClipData() != null) text = intent.getClipData().getItemAt(0).getText();
            String value = text == null ? "" : text.toString().trim();
            Matcher url = LINK.matcher(value);
            if (!value.startsWith("<") && url.find() && Article.kind(Uri.parse(url.group())) != null) {
                download(new URL(url.group()));
                identify();
                return;
            }
            if (value.startsWith("<") || ("text/html".equals(intent.getType()) && !LINK.matcher(value).matches())) {
                if (html == null) html = value;
            } else if (url.find(0)) {
                download(new URL(url.group()));
                identify();
                return;
            }
            if (TextUtils.isEmpty(html) && value.isEmpty()) throw new IOException("empty share");
            name = screen.getString(R.string.shared_page);
            mime = "text/html";
            if (TextUtils.isEmpty(html)) {
                html = "<!doctype html><meta charset=utf-8><div style='white-space:pre-wrap'>"
                    + TextUtils.htmlEncode(value) + "</div>";
            }
            copy(new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
        } else if ("content".equals(uri.getScheme())) {
            mime = resolver.getType(uri);
            try (Cursor rows = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (rows != null && rows.moveToFirst()) name = rows.getString(0);
            } catch (IllegalArgumentException ignored) { /* A provider may omit display names. */ }
            copy(resolver.openInputStream(uri));
        } else {
            download(new URL(uri.toString()));
        }
        identify();
    }

    // Keep the latest meaningful domain across redirects, excluding paths and query parameters.
    private void rememberSource(URL url) {
        try {
            String host = IDN.toASCII(url.getHost(), IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
            if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
            if (host.isEmpty() || host.length() > 253) return;
            if (sourceHost == null || !SHORT_LINKS.contains(host) || SHORT_LINKS.contains(sourceHost)) {
                sourceHost = host;
            }
        } catch (IllegalArgumentException unsupported) {
            // URL literals without a DNS representation can still be downloaded.
        }
    }

    private void download(URL url) throws IOException {
        for (int hop = 0; hop <= 6; hop++) {
            if (!(url.getProtocol().equals("http") || url.getProtocol().equals("https"))
                    || url.getHost().isEmpty() || url.getUserInfo() != null) throw new IOException("invalid URL");
            rememberSource(url);
            Uri article = Uri.parse(url.toString());
            String kind = Article.kind(article);
            if (kind != null) {
                name = new Article(screen, article, kind).save(file) + ".html";
                mime = "text/html";
                return;
            }
            HttpURLConnection http = (HttpURLConnection) url.openConnection();
            try {
                http.setConnectTimeout(10000);
                http.setReadTimeout(30000);
                http.setInstanceFollowRedirects(false);
                http.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) KindleShare/1.0");
                int status = http.getResponseCode();
                if (status >= 300 && status < 400 && http.getHeaderField("Location") != null) {
                    url = new URL(url, http.getHeaderField("Location"));
                    continue;
                }
                if (status != 200) throw new IOException("download failed");
                name = Uri.parse(url.toString()).getLastPathSegment();
                if (TextUtils.isEmpty(name)) name = url.getHost();
                mime = http.getContentType();
                copy(http.getInputStream());
                long size = http.getContentLengthLong();
                if (size >= 0 && size != file.length()) throw new IOException("short read");
                return;
            } finally {
                http.disconnect();
            }
        }
        throw new IOException("too many redirects");
    }

    private void copy(InputStream input) throws IOException {
        if (input == null) throw new IOException("missing stream");
        try (InputStream in = input; FileOutputStream out = new FileOutputStream(file)) {
            byte[] buffer = new byte[65536];
            int count;
            while ((count = in.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                out.write(buffer, 0, count);
            }
        }
    }

    private void identify() throws IOException {
        name = name == null ? "" : name.replaceAll("[\\p{Cntrl}/\\\\:]", " ").trim();
        if (name.isEmpty() || name.startsWith(".")) name = screen.getString(R.string.shared_file);
        if (name.length() > 255) name = name.substring(0, 200) + name.substring(name.length() - 32);
        mime = mime == null ? "" : mime.split(";")[0].trim().toLowerCase(Locale.ROOT);
        byte[] header = new byte[1024];
        int length;
        try (FileInputStream input = new FileInputStream(file)) { length = input.read(header); }
        if (length < 1) throw new IOException("empty file");
        String prefix = new String(header, 0, length, StandardCharsets.UTF_8).trim().toLowerCase(Locale.ROOT);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), options);
        String ext = null;
        if (prefix.startsWith("%pdf-")) ext = "pdf";
        else if (options.outMimeType != null && options.outMimeType.startsWith("image/")) {
            ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(options.outMimeType);
            if (ext == null || !ext.matches("png|gif|jpe?g|bmp|webp")) {
                convertToPng(options);
                ext = "png";
            }
        } else if (prefix.contains("<html") || prefix.contains("<!doctype html")
                || mime.equals("text/html") || mime.equals("application/xhtml+xml")) ext = "html";
        int dot = name.lastIndexOf('.');
        if (ext == null) {
            ext = dot > 0 ? name.substring(dot + 1) : MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
        }
        String stem = dot > 0 ? name.substring(0, dot) : name;
        if (ext != null && ext.length() > 16) ext = null;
        while (stem.getBytes(StandardCharsets.UTF_8).length > 180) {
            stem = stem.substring(0, stem.offsetByCodePoints(stem.length(), -1));
        }
        name = stem + (TextUtils.isEmpty(ext) ? "" : "." + ext);
        if (!"html".equalsIgnoreCase(ext) && !"htm".equalsIgnoreCase(ext)) sourceHost = null;
    }

    private void convertToPng(BitmapFactory.Options options) throws IOException {
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (Math.max(options.outHeight, options.outWidth) / options.inSampleSize > 4096) options.inSampleSize *= 2;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getPath(), options);
        if (bitmap == null) throw new IOException("unsupported format");
        try (FileOutputStream out = new FileOutputStream(file)) {
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException("PNG failed");
        } finally {
            bitmap.recycle();
        }
    }

    JSONObject metadata(String deviceId, boolean auto) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[65536];
            int count;
            while ((count = in.read(buffer)) != -1) hash.update(buffer, 0, count);
        }
        return new JSONObject().put("name", name).put("id", id).put("size", file.length())
            .put("sha256", hex(hash.digest())).put("auto", auto)
            .put("device_id", deviceId).put("device_name", android.os.Build.MODEL).putOpt("source_host", sourceHost);
    }

    static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder();
        for (byte b : bytes) text.append(String.format(Locale.ROOT, "%02x", b & 255));
        return text.toString();
    }

    @Override public void close() { file.delete(); }
}
