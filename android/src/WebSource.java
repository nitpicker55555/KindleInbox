package fun.puzhen.paperinbox;

import android.content.Context;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.*;
import org.json.JSONObject;

final class WebSource {
    private static final Pattern TAG = Pattern.compile("(?is)<(?:link|meta)\\b[^>]{1,4096}>");
    private static final Pattern FIELD = Pattern.compile(
        "(?i)\\s(rel|name|property|href|content)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))");
    private static final Pattern SAVED = Pattern.compile("(?i)<!--\\s*saved from url=\\(\\d+\\)(https?://[^\\s>]+)");

    static String display(Context context, JSONObject item, boolean groupBySender) {
        String site = item.optString("site");
        if (site.equals("@zhihu") || site.equals(context.getString(R.string.legacy_zhihu))) {
            return context.getString(R.string.site_zhihu);
        }
        if (site.equals("@wechat") || site.equals(context.getString(R.string.legacy_wechat))) {
            return context.getString(R.string.site_wechat);
        }
        if (site.equals("@unknown") || site.equals(context.getString(R.string.legacy_unknown_site))) {
            if (!groupBySender) return context.getString(R.string.site_unknown);
        } else if (!site.isEmpty()) return site;
        return groupBySender ? sender(context, item) : "";
    }

    static String sender(Context context, JSONObject item) {
        if (item.optBoolean("note")) return context.getString(R.string.this_kindle);
        String sender = item.optString("source");
        if (sender.isEmpty() || sender.equals(context.getString(R.string.legacy_unknown_device))) {
            return context.getString(R.string.device_unknown);
        }
        return sender;
    }

    static String identifier(JSONObject item, File file) {
        String host = item.isNull("source_host") ? "" : item.optString("source_host");
        if (host.isEmpty()) {
            if (!HtmlPages.supports(file)) return "";
            host = archivedHost(file);
        }
        if (host.isEmpty()) return "@unknown";
        if (domain(host, "zhihu.com")) return "@zhihu";
        if (domain(host, "weixin.qq.com") || domain(host, "wechat.com") || domain(host, "wechat.com.cn")) return "@wechat";
        return host.startsWith("www.") ? host.substring(4) : host;
    }

    private static boolean domain(String host, String suffix) {
        return host.equals(suffix) || host.endsWith("." + suffix);
    }

    // Ignore embedded images and outbound links. Only declared page URLs identify the source.
    private static String archivedHost(File file) {
        char[] head = new char[32768];
        int size = 0;
        try (InputStreamReader in = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            while (size < head.length) {
                int count = in.read(head, size, head.length - size);
                if (count < 0) break;
                size += count;
            }
        } catch (IOException ignored) { return ""; }
        String html = new String(head, 0, size);
        Matcher saved = SAVED.matcher(html);
        if (saved.find()) return hostname(saved.group(1));
        Matcher tags = TAG.matcher(html);
        while (tags.find()) {
            Matcher fields = FIELD.matcher(tags.group());
            String address = null;
            boolean page = false;
            while (fields.find()) {
                String key = fields.group(1).toLowerCase(Locale.ROOT);
                String value = fields.group(2);
                if (value == null) value = fields.group(3);
                if (value == null) value = fields.group(4);
                if (key.equals("href") || key.equals("content")) address = value;
                else if (key.equals("rel")) page |= value.equalsIgnoreCase("canonical");
                else page |= value.equalsIgnoreCase("og:url");
            }
            if (page && address != null) {
                String host = hostname(address);
                if (!host.isEmpty()) return host;
            }
        }
        return "";
    }

    private static String hostname(String value) {
        try {
            URL url = new URL(value.startsWith("//") ? "https:" + value : value);
            if (url.getProtocol().equals("https") || url.getProtocol().equals("http")) {
                return IDN.toASCII(url.getHost(), IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
            }
        } catch (MalformedURLException | IllegalArgumentException ignored) { }
        return "";
    }
}
