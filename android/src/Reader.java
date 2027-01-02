package fun.puzhen.paperinbox;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.SQLException;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.*;

public final class Reader extends Activity {
    // Keep saves, page loads and closes ordered even across activity recreation.
    private static final ExecutorService render = InkStore.worker;
    private static final ExecutorService textWorker = Executors.newSingleThreadExecutor();
    private Future<?> textJob;
    private int textGeneration;
    private boolean readingHtmlText;
    private InkView image;
    private InkStore store;
    private TextView progress, previous, next;
    private DownloadProgress download;
    private WritingTools tools;
    private File file;
    private PdfPages pdf;
    private Future<?> linkJob;
    private PdfLinks links;
    private Runnable pendingTap;
    private final ArrayList<Integer> pageHistory = new ArrayList<>();
    private TextView returnPage;
    private enum Jump { FOLLOW, BACK }
    private Jump jump;
    private HtmlPages html;
    private String id;
    private boolean note, displayed;
    private int page, count = 1, zoom = 100;
    private static final int[] TEXT_SIZES = {80, 90, 100, 110, 125, 150, 175, 200};
    private long readingSince = -1;
    private final Runnable checkpoint = () -> saveReading(true);
    private int pendingSaves;
    private boolean busy;
    private Dialog editor;
    private long focusMark;
    private static Reader visible;

    static boolean writing() {
        return visible != null && (visible.image.writing() || visible.editor != null);
    }

    static boolean supports(File file) {
        return HtmlPages.supports(file) || PdfPages.supports(file) || isPicture(file);
    }

    static boolean isPicture(File file) {
        return file.getName().toLowerCase(Locale.US).matches(".*[.](png|jpe?g|webp|gif|bmp)");
    }

    boolean isPhoto() { return file != null && isPicture(file); }
    boolean isPdf() { return pdf != null; }

    private void present(Dialog dialog) {
        editor = dialog;
        dialog.setOnDismissListener(d -> { if (editor == dialog) editor = null; });
        dialog.show();
    }

    void wallpaper(Bitmap bitmap) {
        if (Delivery.needsStorage(this)) {
            Toast.makeText(this, getString(R.string.allow_storage), Toast.LENGTH_LONG).show();
            return;
        }
        present(new WallpaperEditor(this, file, bitmap));
    }

    void editMark(InkStore.Mark existing, PageText.Selection selection, Bitmap bitmap) {
        InkStore.Mark mark = existing != null ? existing : new InkStore.Mark(0, id, page, zoom, selection.lines, selection.quote, "");
        Bitmap excerpt = null;
        if (mark.quote.isEmpty()) {
            byte[] saved = existing == null ? null : store.preview(mark.id);
            if (saved != null) excerpt = BitmapFactory.decodeByteArray(saved, 0, saved.length);
            if (excerpt == null) excerpt = PageMarks.excerpt(bitmap, mark.regions.get(0));
        }
        present(new HighlightEditor(this, store, mark, excerpt));
    }

    void documentText(android.webkit.ValueCallback<String> ready) {
        if (html == null) {
            ready.onReceiveValue(null);
            return;
        }
        // Read the recovered article across every column, excluding scripts and embedded data.
        Handler handler = new Handler(Looper.getMainLooper());
        java.util.concurrent.atomic.AtomicBoolean done = new java.util.concurrent.atomic.AtomicBoolean();
        Runnable timeout = () -> {
            if (!done.getAndSet(true)) ready.onReceiveValue(null);
        };
        handler.postDelayed(timeout, 20000);
        html.evaluateJavascript("document.body.innerText", value -> {
            if (done.getAndSet(true)) return;
            handler.removeCallbacks(timeout);
            String text = null;
            try {
                if (value != null) {
                    Object decoded = new JSONTokener(value).nextValue();
                    if (decoded instanceof String) text = (String) decoded;
                }
            } catch (JSONException ignored) { }
            ready.onReceiveValue(text);
        });
    }

    void replaceMark(InkStore.Mark previous, InkStore.Mark replacement) {
        if (page == previous.page) image.replaceMark(previous, replacement);
    }

    private TextView action(String name, View.OnClickListener click) {
        TextView view = new TextView(this);
        view.setText(name);
        view.setGravity(Gravity.CENTER);
        view.setTextColor(Color.BLACK);
        view.setTextSize(15);
        view.setPadding(8, 4, 8, 4);
        view.setOnClickListener(click);
        return view;
    }

    private void bar(LinearLayout root, TextView back, TextView... items) {
        View line = new View(this);
        line.setBackgroundColor(Color.BLACK);
        root.addView(line, -1, 2);
        LinearLayout bar = new LinearLayout(this);
        FrameLayout inbox = new FrameLayout(this);
        inbox.addView(back, -1, -1);
        download = new DownloadProgress(this, () -> {
            String state = download.label(false);
            back.setText(state == null ? getString(R.string.inbox) : state);
        });
        int height = Math.round(10 * getResources().getDisplayMetrics().density);
        inbox.addView(download, new FrameLayout.LayoutParams(-1, height, Gravity.BOTTOM));
        bar.addView(inbox, new LinearLayout.LayoutParams(0, -1, 1));
        for (TextView item : items) bar.addView(item, new LinearLayout.LayoutParams(0, -1, 1));
        root.addView(bar, -1, Math.round(48 * getResources().getDisplayMetrics().density));
    }

    void toolChanged() {
        tools.showTool(image.effectiveTool());
        updateSaveStatus();
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (image != null) image.hoverButton(event);
        return super.dispatchGenericMotionEvent(event);
    }

    private void updateSaveStatus() {
        if (image.isDirect()) tools.setStatus(getString(R.string.autosave));
        else if (pendingSaves == 0) tools.setStatus(image.hasInk() ? getString(R.string.saved) : "");
        else tools.setStatus(getString(R.string.saving));
    }

    void persist(int index, List<InkStore.Stroke> added, List<InkStore.Stroke> removed) {
        pendingSaves++;
        int layoutZoom = zoom;
        render.execute(() -> {
            try {
                store.update(id, index, layoutZoom, added, removed);
                runOnUiThread(() -> {
                    pendingSaves--;
                    if (!isDestroyed() && !busy && page == index && pendingSaves == 0 && !image.isDirect()) {
                        updateSaveStatus();
                    }
                });
            } catch (SQLException failure) {
                runOnUiThread(() -> {
                    pendingSaves--;
                    Toast.makeText(getApplicationContext(), getString(R.string.page_failed, index + 1), Toast.LENGTH_LONG).show();
                    if (!isDestroyed() && !isFinishing() && page == index && !busy) show(index);
                });
            }
        });
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        id = getIntent().getStringExtra("id");
        String title;
        try {
            JSONObject item = new JSONObject(Delivery.prefs(this).getString("item_" + id, "{}"));
            title = item.optString("display_name", item.getString("name"));
            note = item.optBoolean("note");
        } catch (JSONException invalid) { finish(); return; }
        if (!note) file = Files.resolve(this, id);
        if (id != null && id.equals(Delivery.prefs(this).getString("pending", null))) {
            Delivery.prefs(this).edit().remove("pending").apply();
        }
        if (!note && file == null) { finish(); return; }
        if (PdfPages.supports(file)) pdf = new PdfPages(this, file);
        if (note) count = Delivery.prefs(this).getInt("pages_" + id, 1);
        store = new InkStore(this);
        page = getIntent().getIntExtra("page", Delivery.prefs(this).getInt("page_" + id, 0));
        focusMark = getIntent().getLongExtra("mark", 0);
        getIntent().removeExtra("page");
        getIntent().removeExtra("mark");
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        image = new InkView(this);
        image.setContentDescription(title);
        FrameLayout sheet = new FrameLayout(this);
        if (HtmlPages.supports(file)) {
            try {
                zoom = getIntent().getIntExtra("zoom", Delivery.prefs(this).getInt("zoom_" + id, 100));
                getIntent().removeExtra("zoom");
                html = new HtmlPages(this, file, zoom);
                sheet.addView(html, HtmlPages.WIDTH, HtmlPages.HEIGHT);
            } catch (RuntimeException unavailable) {
                Toast.makeText(this, getString(R.string.no_webview), Toast.LENGTH_LONG).show();
                finish();
                return;
            }
        }
        sheet.addView(image, -1, -1);
        tools = new WritingTools(this, image);
        sheet.addView(tools);
        root.addView(sheet, new LinearLayout.LayoutParams(-1, 0, 1));
        image.select(InkView.Tool.READ);
        previous = action(getString(R.string.previous), v -> show(page - 1));
        next = action(getString(R.string.next), v -> show(page + 1));
        progress = action(getString(R.string.loading), null);
        TextView back = action(getString(R.string.inbox), v -> {
            startActivity(new Intent(this, Inbox.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            finish();
        });
        TextView open = action(getString(R.string.open_with), v -> Files.open(this, id));
        if (pdf != null) {
            if (state != null && id.equals(state.getString("history_id"))) {
                ArrayList<Integer> saved = state.getIntegerArrayList("history_pages");
                if (saved != null) pageHistory.addAll(saved);
            }
            returnPage = action(getString(R.string.pdf_return), v -> goBack());
            returnPage.setVisibility(pageHistory.isEmpty() ? View.GONE : View.VISIBLE);
            bar(root, back, returnPage, previous, progress, next, open);
        } else if (note) bar(root, back, previous, progress, next);
        else bar(root, back, previous, progress, next, open);
        setContentView(root);
        image.post(() -> show(page));
    }

    @Override protected void onResume() {
        super.onResume();
        if (image != null) {
            visible = this;
            image.setActive(true);
            download.resume();
            if (displayed) saveReading(true);
        }
    }

    @Override protected void onPause() {
        if (readingSince >= 0) saveReading(false);
        if (download != null) download.pause();
        if (image != null) {
            image.setActive(false);
            image.finishStroke();
        }
        if (visible == this) visible = null;
        super.onPause();
    }

    // Start only after the first successful render. Uptime excludes deep sleep.
    private void saveReading(boolean keepReading) {
        image.removeCallbacks(checkpoint);
        SharedPreferences prefs = Delivery.prefs(this);
        if (!prefs.contains("item_" + id)) {
            readingSince = -1;
            return;
        }
        long now = SystemClock.uptimeMillis();
        long elapsed = readingSince < 0 ? 0 : now - readingSince;
        readingSince = keepReading ? now : -1;
        SharedPreferences.Editor saved = prefs.edit();
        if (html != null) saved.putInt("zoom_" + id, zoom);
        saved.putInt("page_" + id, page).putInt("pages_" + id, count)
            .putLong("read_at_" + id, System.currentTimeMillis())
            .putLong("read_ms_" + id, prefs.getLong("read_ms_" + id, 0) + elapsed).apply();
        if (keepReading) image.postDelayed(checkpoint, 60_000L);
    }

    @Override protected void onStop() {
        super.onStop();
        if (pdf != null) {
            PdfPages.clear();
            render.execute(pdf.metadata::release);
        }
        if (html != null) html.trim();
        if (image != null) image.releaseCaches();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level != TRIM_MEMORY_UI_HIDDEN) releaseMemory();
    }

    @Override public void onLowMemory() {
        super.onLowMemory();
        releaseMemory();
    }

    void pageDrawn(Bitmap retired, int previous, int layoutZoom, int drawn) {
        if (html != null) {
            if (retired != null) html.offerBuffer(retired, previous, layoutZoom);
            return;
        }
        if (retired != null) PdfPages.offerBuffer(retired);
        int adjacent = drawn + (drawn < previous ? -1 : 1);
        if (visible == this && !busy && page == drawn && textJob == null && adjacent >= 0 && adjacent < count) {
            pdf.prepareNext(image, adjacent);
        }
    }

    private void releaseMemory() {
        if (pdf != null) render.execute(pdf.metadata::release);
        if (html != null) html.trim();
        PdfPages.trim();
        if (image != null) image.releaseCaches();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (writing()) return;
        setIntent(intent);
        recreate();
    }

    boolean isHtml() { return html != null; }

    int textZoom() { return zoom; }

    void chooseTextSize() {
        if (busy || !displayed || html == null) return;
        String[] labels = new String[TEXT_SIZES.length];
        int selected = 0;
        for (int i = 0; i < labels.length; i++) {
            labels[i] = TEXT_SIZES[i] + "%";
            if (TEXT_SIZES[i] == zoom) selected = i;
        }
        present(new android.app.AlertDialog.Builder(this)
            .setTitle(R.string.text_layout)
            .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                dialog.dismiss();
                if (zoom != TEXT_SIZES[which]) showHtml(page, TEXT_SIZES[which]);
            })
            .setNegativeButton(android.R.string.cancel, null).create());
    }

    boolean compatiblePdf() { return pdf != null && pdf.compatible(); }

    void togglePdf() {
        if (busy || pdf == null) return;
        pdf.toggleRenderer();
        tools.showTool(image.effectiveTool());
        show(page);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (!pageHistory.isEmpty()) {
            state.putString("history_id", id);
            state.putIntegerArrayList("history_pages", new ArrayList<>(pageHistory));
        }
    }

    private void loadLinks(int index) {
        if (linkJob != null) linkJob.cancel(false);
        links = null;
        int token = textGeneration;
        linkJob = textWorker.submit(() -> {
            PdfLinks result = pdf.metadata.links(index);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || token != textGeneration) return;
                links = result;
                Runnable tap = pendingTap;
                pendingTap = null;
                if (tap != null && visible == this && !writing()) tap.run();
            });
        });
    }

    void tapPage(float x, float y, int direction) {
        if (busy) return;
        if (pdf == null || x < 0 || x > 1 || y < 0 || y > 1) {
            turn(direction);
            return;
        }
        if (links == null) {
            // Allow a tap immediately after display without delaying rendering for PDF metadata.
            pendingTap = () -> tapPage(x, y, direction);
            return;
        }
        Integer target = links.at(x, y);
        if (target == null) turn(direction);
        else if (target == PdfLinks.BACK) goBack();
        else if (target != page && target >= 0 && target < count) {
            jump = Jump.FOLLOW;
            show(target);
        }
    }

    private void goBack() {
        if (busy || pageHistory.isEmpty()) return;
        int target = pageHistory.get(pageHistory.size() - 1);
        if (target == page || target < 0 || target >= count) {
            pageHistory.remove(pageHistory.size() - 1);
            returnPage.setVisibility(pageHistory.isEmpty() ? View.GONE : View.VISIBLE);
            return;
        }
        jump = Jump.BACK;
        show(target);
    }

    @Override public void onBackPressed() {
        if (pageHistory.isEmpty()) super.onBackPressed();
        else goBack();
    }

    void turn(int direction) { show(page + direction); }

    private void startLoad() {
        pendingTap = null;
        image.finishStroke();
        image.setEnabled(false);
        image.updateBridge();
        busy = true;
    }

    private void showHtml(int requested, int size) {
        startLoad();
        html.load(requested, size, image.getWidth(), image.getHeight(), (bitmap, index, pages) -> {
            if (bitmap == null) previewFailed();
            else render.execute(() -> display(bitmap, index, pages, size));
        });
    }

    private void show(int requested) {
        if (busy || requested < 0 || (displayed && requested >= count)) return;
        if (html != null) {
            showHtml(requested, zoom);
            return;
        }
        startLoad();
        int width = Math.max(1, image.getWidth());
        int height = Math.max(1, image.getHeight());
        render.execute(() -> {
            try {
                if (note) {
                    display(null, Math.min(requested, count - 1), count, 100);
                } else if (pdf != null) {
                    PdfPages.Page sheet = pdf.load(requested, width, height);
                    display(sheet.bitmap, sheet.index, sheet.count, 100);
                } else {
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inJustDecodeBounds = true;
                    BitmapFactory.decodeFile(file.getPath(), options);
                    options.inJustDecodeBounds = false;
                    options.inSampleSize = 1;
                    while (options.outWidth / options.inSampleSize > width * 1.5 || options.outHeight / options.inSampleSize > height * 1.5) {
                        options.inSampleSize *= 2;
                    }
                    Bitmap bitmap = BitmapFactory.decodeFile(file.getPath(), options);
                    if (bitmap == null) throw new IOException();
                    display(bitmap, 0, 1, 100);
                }
            } catch (OutOfMemoryError pressure) {
                PdfPages.trim();
                runOnUiThread(() -> previewFailed(getString(R.string.memory), getString(R.string.memory_page)));
            } catch (Exception error) {
                runOnUiThread(this::previewFailed);
            }
        });
    }

    private void previewFailed() {
        previewFailed(getString(R.string.preview_failed), getString(R.string.open_elsewhere));
    }

    private void previewFailed(String label, String message) {
        jump = null;
        if (isDestroyed() || isFinishing()) return;
        image.releaseCaches();
        busy = false;
        image.setEnabled(displayed);
        image.updateBridge();
        if (!displayed) progress.setText(label);
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void display(Bitmap bitmap, int index, int pages, int layoutZoom) {
        List<InkStore.Stroke> ink;
        List<InkStore.Mark> marks;
        try {
            ink = store.load(id, index, layoutZoom);
            marks = store.marks(id, index, layoutZoom);
        } catch (SQLException failure) {
            runOnUiThread(this::previewFailed);
            return;
        }
        runOnUiThread(() -> {
            if (isDestroyed() || isFinishing()) {
                if (pdf == null && bitmap != null) bitmap.recycle();
                return;
            }
            boolean reflow = zoom != layoutZoom;
            int direction = index < page && !reflow ? -1 : 1;
            image.display(bitmap, index, ink, marks, focusMark);
            zoom = layoutZoom;
            if (reflow || pdf != null) tools.showTool(image.effectiveTool());
            image.setEnabled(true);
            image.updateBridge();
            updateSaveStatus();
            if (!displayed || reflow) {
                // Let Android commit the new page and its ink before requesting GC16.
                image.postOnAnimation(() -> image.postDelayed(() -> {
                    if (visible == this && !isFinishing()) DirectInk.fullRefresh();
                }, 170));
            }
            // Keep the return path intact until the destination has actually loaded.
            if (jump != null) {
                if (jump == Jump.BACK) pageHistory.remove(pageHistory.size() - 1);
                else {
                    if (pageHistory.size() == 32) pageHistory.remove(0);
                    pageHistory.add(page);
                }
                jump = null;
                returnPage.setVisibility(pageHistory.isEmpty() ? View.GONE : View.VISIBLE);
            }
            displayed = true;
            page = index;
            count = pages;
            previous.setVisibility(page > 0 ? View.VISIBLE : View.INVISIBLE);
            next.setVisibility(page + 1 < pages ? View.VISIBLE : View.INVISIBLE);
            progress.setText((page + 1) + " / " + pages);
            if (visible == this) saveReading(true);
            if (focusMark != 0) {
                for (InkStore.Mark mark : marks) {
                    if (mark.id == focusMark) {
                        editMark(mark, null, bitmap);
                        break;
                    }
                }
                focusMark = 0;
            }
            busy = false;
            textGeneration++;
            if (pdf != null) loadLinks(index);
            if (textJob != null) textJob.cancel(false);
            textJob = null;
            readingHtmlText = false;
            if (html != null) {
                int token = textGeneration;
                image.postDelayed(() -> {
                    if (visible == this && !busy && token == textGeneration && !writing()) {
                        html.prepare(index + direction);
                    }
                }, 250);
            }
        });
    }

    void requestText() {
        if (busy || textJob != null || readingHtmlText) return;
        if (html == null) {
            if (pdf != null) loadText(null);
            return;
        }
        readingHtmlText = true;
        int token = textGeneration;
        html.readText(page, data -> {
            if (isDestroyed() || token != textGeneration) return;
            readingHtmlText = false;
            if (!busy) loadText(data);
        });
    }

    private void loadText(String htmlText) {
        int token = textGeneration;
        int index = page;
        textJob = textWorker.submit(() -> {
            PageText text = pdf != null ? PdfText.read(this, file, index) : PageText.fromHtml(htmlText);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || token != textGeneration) return;
                textJob = null;
                image.textReady(text);
            });
        });
    }

    void exportPage() {
        if (busy || !displayed) return;
        if (Delivery.needsStorage(this)) {
            Toast.makeText(this, getString(R.string.export_storage), Toast.LENGTH_LONG).show();
            return;
        }
        image.finishStroke();
        PdfPages.clear();
        Bitmap copy;
        try {
            copy = image.snapshot();
        } catch (OutOfMemoryError pressure) {
            releaseMemory();
            Toast.makeText(this, getString(R.string.export_memory), Toast.LENGTH_LONG).show();
            return;
        }
        tools.exporting(true);
        String name = getString(R.string.export_prefix, getString(note ? R.string.note : R.string.annotation),
            id.substring(0, 8), page + 1);
        render.execute(() -> {
            File root = Delivery.root(this);
            File directory = new File(root, getString(R.string.legacy_export_folder));
            if (!directory.isDirectory()) directory = new File(root, getString(R.string.annotation));
            File output = null;
            String result;
            try {
                if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException();
                output = File.createTempFile(name, ".png", directory);
                try (FileOutputStream stream = new FileOutputStream(output)) {
                    if (!copy.compress(Bitmap.CompressFormat.PNG, 100, stream)) throw new IOException();
                    stream.getFD().sync();
                }
                result = getString(R.string.exported, output.getAbsolutePath());
            } catch (IOException | SecurityException failure) {
                if (output != null) output.delete();
                result = getString(R.string.export_failed);
            } finally {
                copy.recycle();
            }
            String message = result;
            runOnUiThread(() -> {
                tools.exporting(false);
                Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG).show();
            });
        });
    }

    @Override protected void onDestroy() {
        if (linkJob != null) linkJob.cancel(false);
        if (textJob != null) textJob.cancel(false);
        if (editor != null) editor.dismiss();
        if (html != null) html.close();
        if (pdf != null) render.execute(pdf::close);
        if (store != null) render.execute(store::close);
        super.onDestroy();
    }
}
