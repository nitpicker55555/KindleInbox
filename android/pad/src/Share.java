package fun.puzhen.papershare;

import android.app.Activity;
import android.content.*;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import fun.puzhen.paper.Pairing;
import java.util.*;
import org.json.JSONObject;

/** Entry point for both single and multiple items from Android's Sharesheet. */
public final class Share extends Activity {
    private LinearLayout root;
    private TextView filename, sending, receiving, status;
    private ProgressBar upload, receipt;
    private Button close;
    private Thread worker;
    private final List<String> pending = new ArrayList<>();
    private int total;

    void articleStatus(String text) {
        runOnUiThread(() -> filename.setText(text));
    }

    void showBrowser(android.webkit.WebView browser) {
        int height = Math.min(dp(305), getResources().getDisplayMetrics().heightPixels / 3);
        root.addView(browser, 2, new LinearLayout.LayoutParams(-1, height));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView label(String text, int size, int margin) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setPadding(0, dp(margin), 0, dp(4));
        root.addView(view, -1, -2);
        return view;
    }

    private ProgressBar bar() {
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        root.addView(bar, -1, dp(12));
        return bar;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null || !(Intent.ACTION_SEND.equals(getIntent().getAction())
                || Intent.ACTION_SEND_MULTIPLE.equals(getIntent().getAction()))) {
            finish();
            return;
        }
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(24), dp(20), dp(24), dp(12));
        label("发送到 Kindle", 22, 0).setTypeface(Typeface.DEFAULT_BOLD);
        filename = label("正在读取分享内容…", 16, 10);
        filename.setMaxLines(2);
        sending = label("发送", 14, 16);
        upload = bar();
        receiving = label("Kindle 接收", 14, 12);
        receipt = bar();
        status = label("", 14, 12);
        close = new Button(this);
        close.setText("关闭");
        close.setOnClickListener(v -> finish());
        close.setVisibility(View.GONE);
        LinearLayout.LayoutParams buttons = new LinearLayout.LayoutParams(-2, -2);
        buttons.gravity = Gravity.END;
        root.addView(close, buttons);
        setContentView(root);
        setFinishOnTouchOutside(false);
        int width = Math.min(dp(416), getResources().getDisplayMetrics().widthPixels - dp(24));
        getWindow().setLayout(width, -2);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        worker = new Thread(this::sendAll, "Kindle share");
        worker.start();
    }

    @Override protected void onDestroy() {
        if (worker != null) worker.interrupt();
        super.onDestroy();
    }

    private static synchronized String identity(Context context) throws IOException {
        SharedPreferences prefs = context.getSharedPreferences("device", MODE_PRIVATE);
        String id = prefs.getString("id", null);
        if (id == null) {
            id = UUID.randomUUID().toString().replace("-", "");
            if (!prefs.edit().putString("id", id).commit()) throw new IOException("storage unavailable");
        }
        return id;
    }

    static int percent(long sent, long size) {
        return (int) Math.min(99, 100.0 * sent / Math.max(size, 1));
    }

    void progress(String route, int up, int down) {
        runOnUiThread(() -> {
            sending.setText(route + "    " + up + "%");
            receiving.setText("Kindle 接收    " + down + "%");
            upload.setProgress(up);
            receipt.setProgress(down);
        });
    }

    private void sendAll() {
        String failure = "请打开「发送到 Kindle」导入 kindle-share.json";
        int done = 0;
        try {
            if (!Pairing.configured(this)) { finishWith(failure); return; }
            JSONObject pairing = Pairing.current(this);
            QueueSender queue = pairing.optString("server").isEmpty() ? null : new QueueSender(pairing, this);
            String deviceId = identity(this);
            Intent intent = getIntent();
            failure = "无法读取分享内容";
            List<Uri> items = SharedDocument.attachments(intent);
            total = Math.max(1, items.size());
            for (int i = 0; i < total; i++) {
                if (Thread.currentThread().isInterrupted()) return;
                failure = "读取失败，请检查文件或链接";
                try (SharedDocument doc = new SharedDocument(this)) {
                    doc.read(getContentResolver(), items.isEmpty() ? null : items.get(i), intent);
                    JSONObject meta = doc.metadata(deviceId, i == total - 1);
                    String title = (total == 1 ? "" : (i + 1) + "/" + total + "  ") + meta.getString("name");
                    runOnUiThread(() -> filename.setText(title));
                    progress("正在查找同网设备", 0, 0);
                    failure = "发送失败，请检查网络连接";
                    boolean direct;
                    try {
                        direct = new LocalSender(pairing).send(doc, meta, this);
                    } catch (Exception unavailable) {
                        direct = false;
                    }
                    if (Thread.currentThread().isInterrupted()) return;
                    if (!direct) {
                        if (queue == null) {
                            failure = "仅局域网模式，请确认 Kindle 已亮屏、已配对且连接同一 Wi-Fi";
                            throw new IOException();
                        }
                        if (!queue.send(doc, meta)) pending.add(doc.id);
                    }
                    done++;
                }
            }
            if (!pending.isEmpty()) waitForReceipt(queue);
            if (pending.isEmpty()) {
                finishWith(total == 1 ? "Kindle 已签收" : total + " 份文件均已签收");
            }
        } catch (Exception error) {
            if (error instanceof Article.Failure) failure = error.getMessage();
            else if (error instanceof java.net.SocketTimeoutException) failure += "（连接超时）";
            else if (error instanceof javax.net.ssl.SSLException) failure += "（安全连接失败）";
            else if (error instanceof java.net.UnknownHostException) failure += "（域名解析失败）";
            finishWith(done == 0 ? failure : "已发送 " + done + " 份，" + failure);
        }
    }

    private void finishWith(String message) {
        runOnUiThread(() -> {
            status.setText(message);
            close.setVisibility(View.VISIBLE);
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        });
    }

    private void waitForReceipt(QueueSender queue) throws InterruptedException {
        finishWith("已存入中转队列，Kindle 联网后自动接收");
        long deadline = SystemClock.elapsedRealtime() + 60000;
        while (!pending.isEmpty() && !Thread.currentThread().isInterrupted() && SystemClock.elapsedRealtime() < deadline) {
            int partial = 0;
            try {
                JSONObject job = queue.status(pending.get(0));
                if (!job.isNull("received")) pending.remove(0);
                else partial = percent(job.optLong("downloaded"), job.getLong("size"));
            } catch (Exception retry) {
                Thread.sleep(1200);
                continue;
            }
            progress("发送完成", 100, ((total - pending.size()) * 100 + partial) / total);
            if (!pending.isEmpty()) Thread.sleep(partial > 0 ? 700 : 1200);
        }
    }
}
