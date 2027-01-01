package fun.puzhen.papershare;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

final class QueueSender {
    private final String endpoint;
    private final String token;
    private final Share screen;

    QueueSender(JSONObject config, Share screen) throws Exception {
        this.screen = screen;
        token = config.getString("sender");
        endpoint = config.getString("server");
    }

    private JSONObject request(String path, JSONObject payload, RandomAccessFile file) throws Exception {
        HttpURLConnection http = (HttpURLConnection) new URL(endpoint + path).openConnection(Proxy.NO_PROXY);
        try {
            http.setUseCaches(false);
            http.setInstanceFollowRedirects(false);
            http.setConnectTimeout(10000);
            http.setReadTimeout(file != null ? 90000 : 10000);
            http.setRequestProperty("Authorization", "Bearer " + token);
            if (file != null) {
                http.setDoOutput(true);
                http.setRequestMethod("PUT");
                http.setRequestProperty("Content-Type", "application/octet-stream");
                long size = file.length();
                int length = (int) Math.min(4 * 1024 * 1024, size - file.getFilePointer());
                http.setFixedLengthStreamingMode(length);
                try (OutputStream out = http.getOutputStream()) {
                    byte[] data = new byte[65536];
                    while (length > 0) {
                        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                        int count = Math.min(length, data.length);
                        file.readFully(data, 0, count);
                        out.write(data, 0, count);
                        screen.progress(screen.getString(R.string.upload), Share.percent(file.getFilePointer(), size), 0);
                        length -= count;
                    }
                }
            } else if (payload != null) {
                byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
                http.setDoOutput(true);
                http.setRequestMethod("POST");
                http.setRequestProperty("Content-Type", "application/json");
                http.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out = http.getOutputStream()) { out.write(bytes); }
            }
            int code = http.getResponseCode();
            if (code != 200) {
                if (code >= 500 || code == 408 || code == 429) throw new IOException("retryable response");
                throw new IllegalStateException("queue rejected request");
            }
            try (BufferedReader input = new BufferedReader(new InputStreamReader(http.getInputStream(), StandardCharsets.UTF_8))) {
                return new JSONObject(input.readLine());
            }
        } finally {
            http.disconnect();
        }
    }

    boolean send(SharedDocument doc, JSONObject meta) throws Exception {
        String path = "/jobs/" + doc.id + "/";
        screen.progress(screen.getString(R.string.upload), 0, 0);
        try (RandomAccessFile file = new RandomAccessFile(doc.file, "r")) {
            for (int attempt = 0; ; attempt++) {
                try {
                    JSONObject job = request("/jobs", meta, null);
                    if (job.isNull("ready")) {
                        file.seek(job.getLong("offset"));
                        while (file.getFilePointer() < file.length()) {
                            JSONObject result = request(path + file.getFilePointer(), null, file);
                            if (result.getLong("offset") != file.getFilePointer()) throw new IOException("wrong offset");
                        }
                        job = request(path + "finish", new JSONObject(), null);
                    }
                    if (job.isNull("ready")) throw new IOException("incomplete job");
                    boolean received = !job.isNull("received");
                    screen.progress(screen.getString(R.string.upload), 100, received ? 100 : 0);
                    return received;
                } catch (IOException unavailable) {
                    if (Thread.currentThread().isInterrupted() || attempt == 3) throw unavailable;
                    Thread.sleep(600L << attempt);
                }
            }
        }
    }

    JSONObject status(String id) throws Exception {
        return request("/status/" + id, null, null);
    }
}
