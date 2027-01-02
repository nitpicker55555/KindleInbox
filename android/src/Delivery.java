package fun.puzhen.paperinbox;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import fun.puzhen.paper.Pairing;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

final class Delivery {
    static final String STORAGE = android.Manifest.permission.WRITE_EXTERNAL_STORAGE;

    static final class Failure extends IOException {
        final int message;
        final String detail;

        Failure(int message) { this(message, ""); }

        Failure(int message, String detail) {
            this.message = message;
            this.detail = detail;
        }
    }

    private final Context context;
    private final SharedPreferences prefs;
    private final JSONObject config;
    private final String server;
    private static final ExecutorService reports = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean reporting = new AtomicBoolean();
    private String key;

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("inbox", Context.MODE_PRIVATE);
    }

    static boolean needsStorage(Context context) {
        return Build.VERSION.SDK_INT <= 28 && context.checkSelfPermission(STORAGE) != PackageManager.PERMISSION_GRANTED;
    }

    static File root(Context context) {
        if (Build.VERSION.SDK_INT <= 28) {
            return new File(Environment.getExternalStorageDirectory(), "Books/KindlePush");
        }
        return context.getExternalFilesDir("Inbox");
    }

    static File file(Context context, JSONObject row) throws JSONException {
        String id = row.getString("id");
        String name = row.getString("name");
        if (!id.matches("[a-f0-9]{32}") || name.isEmpty() || name.contains("/") || name.contains("\\")
                || name.equals(".") || name.equals("..") || name.equals(".partial")) {
            throw new JSONException(context.getString(R.string.invalid_name));
        }
        return new File(new File(root(context), id), name);
    }

    Delivery(Context context) throws IOException {
        this.context = context;
        prefs = prefs(context);
        config = Pairing.current(context);
        server = config.optString("server");
        if (server.isEmpty()) return;
        key = prefs.getString("key_" + server, null);
        if (key == null) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            key = hex(random);
            if (!prefs.edit().putString("key_" + server, key).commit()) throw new Failure(R.string.sync_registration);
        }
    }

    static String hex(byte[] data) {
        String digits = "0123456789abcdef";
        StringBuilder out = new StringBuilder();
        for (byte b : data) out.append(digits.charAt((b & 255) >> 4)).append(digits.charAt(b & 15));
        return out.toString();
    }

    private HttpURLConnection connect(String path) throws IOException {
        if (server.isEmpty() || !server.equals(Pairing.current(context).optString("server"))) {
            throw new Failure(R.string.sync_relay);
        }
        URL url = new URL(server + path);
        HttpURLConnection http = (HttpURLConnection) url.openConnection();
        http.setConnectTimeout(15000);
        http.setReadTimeout(path.equals("/explain") ? 100000 : 40000);
        http.setInstanceFollowRedirects(false);
        http.setUseCaches(false);
        http.setRequestProperty("User-Agent", "KindlePush/1.0");
        http.setRequestProperty("Accept-Encoding", "identity");
        String token = path.equals("/pair") ? config.optString("pair") : key;
        http.setRequestProperty("Authorization", "Bearer " + token);
        return http;
    }

    private JSONObject request(String path, JSONObject payload) throws Exception {
        HttpURLConnection http = connect(path);
        try {
            if (payload != null) {
                byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
                http.setDoOutput(true);
                http.setFixedLengthStreamingMode(bytes.length);
                http.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = http.getOutputStream()) { out.write(bytes); }
            }
            int status = http.getResponseCode();
            if (status == 409 && path.equals("/pair")) throw new Failure(R.string.sync_pairing);
            if (status != 200 && (path.equals("/explain") || path.startsWith("/context/"))) throw aiFailure(status);
            if (status != 200) throw new Failure(R.string.sync_http, Integer.toString(status));
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(http.getInputStream(), StandardCharsets.UTF_8))) {
                return new JSONObject(reader.readLine());
            }
        } finally {
            http.disconnect();
        }
    }

    // Progress is best-effort. A slow uplink must never delay the download or ACK.
    private void report(String id, long bytes) {
        if (!reporting.compareAndSet(false, true)) return;
        reports.execute(() -> {
            try {
                request("/progress/" + id, new JSONObject().put("downloaded", bytes));
            } catch (Exception ignored) {
                // The next sample, or the final ACK, supersedes this update.
            } finally {
                reporting.set(false);
            }
        });
    }

    private void transfer(String id, String name, File part, long size) throws IOException {
        long offset = part.length();
        int initial = offset > 0 && offset <= size ? (int) (offset * 100.0 / size) : 0;
        DownloadProgress.update(name, initial);
        if (part.exists() && offset == size) return;
        HttpURLConnection http = connect("/file/" + id);
        try {
            if (offset > 0 && offset < size) http.setRequestProperty("Range", "bytes=" + offset + "-");
            int code = http.getResponseCode();
            if (code == 200) offset = 0;
            else if (code != 206 || !("bytes " + offset + "-" + (size-1) + "/" + size).equals(http.getHeaderField("Content-Range"))) {
                throw new Failure(R.string.sync_download, Integer.toString(code));
            }
            try (InputStream in = http.getInputStream()) {
                writeFile(id, name, part, size, offset, in, null);
            }
        } finally {
            http.disconnect();
        }
    }

    private void writeFile(String id, String name, File part, long size, long offset,
                           InputStream in, DataOutputStream local) throws IOException {
        if (size - offset > part.getParentFile().getUsableSpace() - 16 * 1024 * 1024) {
            throw new Failure(R.string.sync_storage);
        }
        try (FileOutputStream out = new FileOutputStream(part, offset > 0)) {
            byte[] buffer = new byte[65536];
            long lastUpdate = 0, lastReport = 0;
            int shown = -1;
            final int block = 256 * 1024;
            while (offset < size) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                int limit = (int) Math.min(buffer.length, size - offset);
                if (local != null) limit = Math.min(limit, block - (int) (offset % block));
                int count = in.read(buffer, 0, limit);
                if (count < 0) throw new Failure(R.string.sync_interrupted);
                out.write(buffer, 0, count);
                offset += count;
                long now = SystemClock.elapsedRealtime();
                int percent = (int) Math.min(99, offset * 100.0 / size);
                if (now - lastUpdate >= 200 && percent != shown) {
                    DownloadProgress.update(name, percent);
                    shown = percent;
                    lastUpdate = now;
                }
                if (local != null) {
                    if (offset % block == 0 || offset == size) local.writeBytes(offset + "\n");
                } else if (id != null && offset < size && now - lastReport >= 1000) {
                    report(id, offset);
                    lastReport = now;
                }
            }
            out.getFD().sync();
        }
        if (part.length() != size) throw new Failure(R.string.sync_length);
    }

    private String checksum(File file) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[65536];
            int count;
            while ((count = in.read(buffer)) != -1) sha.update(buffer, 0, count);
        }
        return hex(sha.digest());
    }

    void receive(JSONObject row, InputStream direct, DataOutputStream reply) throws Exception {
        String id = row.getString("id");
        String sha = row.getString("sha256");
        file(context, row); // Validate the original name and ID before choosing a suffix.
        // A retry after a lost ACK must not bring back a file deleted on the Kindle.
        String removed = prefs.getString("removed_" + id, null);
        if (removed != null) {
            if (!sha.equals(removed)) throw new Failure(R.string.sync_mismatch);
            if (reply != null) reply.writeBytes("exists\n");
            acknowledge(id, sha, reply);
            return;
        }
        String stored = prefs.getString("item_" + id, null);
        if (stored != null) {
            JSONObject saved = new JSONObject(stored);
            String original = saved.optString("original_name", saved.optString("name"));
            if (!row.getString("name").equals(original) || !sha.equals(saved.optString("sha256"))) {
                throw new Failure(R.string.sync_mismatch);
            }
            row.put("name", saved.getString("name"));
        } else {
            new Catalog(context).assign(row);
        }
        File target = file(context, row);
        File folder = target.getParentFile();
        if (!folder.isDirectory() && !folder.mkdirs()) throw new Failure(R.string.sync_folder);
        File part = new File(folder, ".partial");
        if (reply != null) {
            if (row.getLong("size") < 0 || !sha.matches("[0-9a-f]{64}")) throw new Failure(R.string.sync_metadata);
            reply.writeBytes(target.exists() ? "exists\n" : "ready\n");
        }
        if (!target.exists()) {
            if (direct != null) {
                DownloadProgress.update(target.getName(), 0);
                writeFile(id, target.getName(), part, row.getLong("size"), 0, direct, reply);
            } else {
                transfer(id, target.getName(), part, row.getLong("size"));
            }
            DownloadProgress.update(target.getName(), 100);
            if (!sha.equals(checksum(part))) {
                part.delete();
                throw new Failure(R.string.sync_checksum);
            }
            if (!part.renameTo(target)) throw new Failure(R.string.sync_save);
        } else if (!sha.equals(checksum(target))) {
            throw new Failure(R.string.sync_conflict);
        }
        // A lost response after a successful receipt must never reopen or duplicate an item.
        if (stored == null) record(row, target);
        acknowledge(id, sha, reply);
    }

    private void record(JSONObject row, File target) throws Exception {
        String id = row.getString("id");
        row.put("saved", System.currentTimeMillis()).put("site", WebSource.identifier(row, target));
        SharedPreferences.Editor edit = prefs.edit().putString("item_" + id, row.toString());
        if (row.getInt("auto") == 1 && prefs.getBoolean("auto", true) && Reader.supports(target)) {
            edit.putString("pending", id);
        }
        if (!edit.commit()) throw new Failure(R.string.sync_record);
        PdfPages.prepare(context, target, 0);
    }

    // A local copy has no remote job. A null transfer ID suppresses relay progress reports.
    void importFile(String name, long size, InputStream input) throws Exception {
        if (input == null || size <= 0 || !Reader.supports(new File(name))) throw new Failure(R.string.import_error);
        String id = java.util.UUID.randomUUID().toString().replace("-", "");
        JSONObject row = new JSONObject().put("id", id).put("name", name).put("size", size).put("auto", 1)
            .put("transport", "local").put("device_id", "local-import").put("device_name", "VeraDroid");
        file(context, row);
        new Catalog(context).assign(row);
        File target = file(context, row);
        File folder = target.getParentFile();
        if (!folder.mkdirs()) throw new Failure(R.string.sync_folder);
        File part = new File(folder, ".partial");
        try {
            DownloadProgress.update(name, 0);
            writeFile(null, name, part, size, 0, input, null);
            if (input.read() != -1) throw new Failure(R.string.sync_length);
            DownloadProgress.update(name, 100);
            row.put("sha256", checksum(part));
            if (!part.renameTo(target)) throw new Failure(R.string.sync_save);
            record(row, target);
        } finally {
            DownloadProgress.update(null, 0);
            if (!prefs.contains("item_" + id)) {
                part.delete();
                target.delete();
                folder.delete();
            }
        }
    }

    private void acknowledge(String id, String sha, DataOutputStream reply) throws Exception {
        if (reply != null) reply.writeBytes("saved " + id + "\n");
        else request("/ack/" + id, new JSONObject().put("sha256", sha));
    }

    private static Failure aiFailure(int status) {
        switch (status) {
            case 402: return new Failure(R.string.ai_credit);
            case 413: return new Failure(R.string.ai_limit);
            case 429: return new Failure(R.string.ai_rate);
            case 403:
            case 404:
            case 503: return new Failure(R.string.ai_config);
            case 409:
            case 422: return new Failure(R.string.ai_document_error);
            default: return new Failure(R.string.ai_error);
        }
    }

    // Upload the original separately from the prompt, in fixed-size buffers. A digest
    // identifies the parsed file on the paired relay for subsequent highlights.
    String attach(File file, String webText, java.util.function.Consumer<String> progress) throws Exception {
        if (server.isEmpty()) throw new Failure(R.string.ai_config);
        if (file == null) throw new Failure(R.string.ai_document_error);
        String name = file.getName();
        String kind = name.substring(name.lastIndexOf('.') + 1).toLowerCase(java.util.Locale.US);
        if (kind.equals("jpeg")) kind = "jpg";
        byte[] text = null;
        if (HtmlPages.supports(file)) {
            if (webText == null || webText.trim().isEmpty()) throw new Failure(R.string.ai_document_error);
            kind = "txt";
            text = webText.getBytes(StandardCharsets.UTF_8);
        }
        long size = text == null ? file.length() : text.length;
        int limit = kind.equals("pdf") ? 100 : kind.equals("txt") ? 8 : 64;
        if (size > (limit * 1024L * 1024L)) throw new Failure(R.string.ai_limit);
        String ident = text == null ? checksum(file) : hex(MessageDigest.getInstance("SHA-256").digest(text));
        String path = "/context/" + ident;
        String state = request(path, null).getString("state");
        if (state.equals("ready")) return ident;
        if (!state.equals("processing")) {
            HttpURLConnection http = connect(path);
            try {
                http.setRequestMethod("PUT");
                http.setDoOutput(true);
                http.setFixedLengthStreamingMode(size);
                http.setRequestProperty("X-Document-Type", kind);
                http.setRequestProperty("Content-Type", "application/octet-stream");
                try (InputStream source = text == null ? new FileInputStream(file) : new ByteArrayInputStream(text);
                     OutputStream out = http.getOutputStream()) {
                    byte[] buf = new byte[65536];
                    long sent = 0, reportAt = 0;
                    int count;
                    while ((count = source.read(buf)) != -1) {
                        out.write(buf, 0, count);
                        sent += count;
                        long now = SystemClock.uptimeMillis();
                        if (now >= reportAt || sent == size) {
                            progress.accept(context.getString(R.string.ai_upload, (int) (100L * sent / size)));
                            reportAt = now + 800;
                        }
                    }
                }
                int status = http.getResponseCode();
                if (status != 200) throw aiFailure(status);
            } finally {
                http.disconnect();
            }
        }
        progress.accept(context.getString(R.string.ai_parsing));
        long deadline = SystemClock.elapsedRealtime() + 300_000;
        while (SystemClock.elapsedRealtime() < deadline) {
            JSONObject result = request(path, null);
            switch (result.getString("state")) {
                case "ready": return ident;
                case "failed": throw aiFailure(result.getInt("error"));
                case "processing": Thread.sleep(1500); break;
                default: throw new Failure(R.string.ai_document_error);
            }
        }
        throw new Failure(R.string.ai_document_error);
    }


    String explain(JSONObject selection) throws Exception {
        if (server.isEmpty()) throw new Failure(R.string.ai_config);
        return request("/explain", selection).getString("answer");
    }

    boolean waitForJobs() throws Exception {
        return request("/wait", null).getBoolean("pending");
    }

    void sync() throws Exception {
        if (needsStorage(context)) throw new Failure(R.string.sync_permission);
        if (server.isEmpty()) return;
        if (!server.equals(prefs.getString("paired", null))) {
            request("/pair", new JSONObject().put("key", key));
            prefs.edit().putString("paired", server).commit();
        }
        JSONArray jobs = request("/inbox", null).getJSONArray("jobs");
        Exception error = null;
        for (int i = 0; i < jobs.length(); i++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            try {
                receive(jobs.getJSONObject(i), null, null);
            } catch (IOException failure) {
                error = failure;
            } finally {
                DownloadProgress.update(null, 0);
            }
        }
        if (error != null) throw error;
        prefs.edit().putLong("last", System.currentTimeMillis()).apply();
    }
}
