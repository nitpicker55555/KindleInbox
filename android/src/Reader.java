package fun.puzhen.paperinbox;

import android.app.Activity;
import android.app.AlertDialog;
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
import java.util.List;
import java.util.Locale;
import java.util.concurrent.*;

public final class Reader extends Activity {
    // Keep saves, page loads and closes ordered even across activity recreation.
    private static final ExecutorService render = InkStore.worker;
    private static final ExecutorService textWorker = Executors.newSingleThreadExecutor();
    private Future<?> textJob;
    private int textGeneration;
    private InkView image;
    private InkStore store;
    private TextView progress, previous, next;
    private DownloadProgress download;
    private WritingTools tools;
    private File file;
    private PdfPages pdf;
    private HtmlPages html;
    private String id;
    private boolean note, displayed;
    private int page, count = 1;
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
        InkStore.Mark mark = existing != null ? existing : new InkStore.Mark(0, id, page, selection.lines, selection.quote, "");
        Bitmap excerpt = mark.quote.isEmpty() ? PageMarks.excerpt(bitmap, mark.regions.get(0)) : null;
        int padding = Math.round(20 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(padding, padding, padding, 0);
        if (excerpt == null) {
            TextView original = new TextView(this);
            original.setText(mark.quote);
            original.setTextIsSelectable(true);
            original.setTextSize(17);
            original.setTextColor(Color.BLACK);
            original.setMaxLines(6);
            original.setVerticalScrollBarEnabled(true);
            root.addView(original, -1, -2);
            original.setPadding(0, 0, 0, padding / 2);
        } else {
            ImageView preview = new ImageView(this);
            preview.setImageBitmap(excerpt);
            preview.setAdjustViewBounds(true);
            preview.setMaxHeight(getResources().getDisplayMetrics().heightPixels / 5);
            root.addView(preview, -1, -2);
        }
        EditText comment = new EditText(this);
        comment.setMinLines(2);
        comment.setMaxLines(6);
        comment.setGravity(Gravity.TOP);
        comment.setHint(getString(R.string.comment));
        comment.setText(mark.comment);
        comment.setSelection(comment.length());
        root.addView(comment, -1, -2);
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
            .setTitle(getString(existing == null ? R.string.new_mark : R.string.edit_mark, page + 1))
            .setView(root).setNegativeButton(getString(R.string.cancel), null).setPositiveButton(getString(R.string.save), null);
        if (existing != null) builder.setNeutralButton(getString(R.string.delete), null);
        AlertDialog dialog = builder.create();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        present(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v ->
            changeMark(dialog, mark, excerpt, comment.getText().toString().trim(), false));
        if (existing != null) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v ->
            new AlertDialog.Builder(this).setMessage(getString(R.string.delete_mark)).setNegativeButton(getString(R.string.cancel), null)
                .setPositiveButton(getString(R.string.delete), (d, which) -> changeMark(dialog, mark, excerpt, "", true)).show());
    }

    private void enableEditor(AlertDialog dialog, boolean enabled) {
        dialog.setCancelable(enabled);
        int[] buttons = { AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL };
        for (int action : buttons) {
            Button button = dialog.getButton(action);
            if (button != null) button.setEnabled(enabled);
        }
    }

    private void changeMark(AlertDialog dialog, InkStore.Mark mark, Bitmap excerpt, String comment, boolean delete) {
        enableEditor(dialog, false);
        render.execute(() -> {
            try {
                InkStore.Mark saved;
                if (delete) {
                    store.deleteMark(mark.id);
                    saved = null;
                } else {
                    byte[] data = null;
                    if (mark.id == 0 && excerpt != null) {
                        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                        if (!excerpt.compress(Bitmap.CompressFormat.JPEG, 90, buffer)) throw new IOException();
                        data = buffer.toByteArray();
                    }
                    saved = store.saveMark(mark, comment, data);
                }
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    if (page == mark.page) image.replaceMark(mark, saved);
                    dialog.dismiss();
                });
            } catch (IOException | SQLException error) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    enableEditor(dialog, true);
                    Toast.makeText(this, getString(R.string.mark_failed), Toast.LENGTH_LONG).show();
                });
            }
        });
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
        render.execute(() -> {
            try {
                store.update(id, index, added, removed);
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
        if (PdfPages.supports(file)) pdf = new PdfPages(file);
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
                html = new HtmlPages(this, file);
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
        if (note) bar(root, back, previous, progress, next);
        else bar(root, back, previous, progress, next, action(getString(R.string.open_with), v -> Files.open(this, id)));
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
        prefs.edit().putInt("page_" + id, page).putInt("pages_" + id, count)
            .putLong("read_at_" + id, System.currentTimeMillis())
            .putLong("read_ms_" + id, prefs.getLong("read_ms_" + id, 0) + elapsed).apply();
        if (keepReading) image.postDelayed(checkpoint, 60_000L);
    }

    @Override protected void onStop() {
        super.onStop();
        if (pdf != null) PdfPages.clear();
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

    private void releaseMemory() {
        PdfPages.trim();
        if (image != null) image.releaseCaches();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (writing()) return;
        setIntent(intent);
        recreate();
    }

    void turn(int direction) { show(page + direction); }

    private void show(int requested) {
        if (busy || requested < 0 || (displayed && requested >= count)) return;
        image.finishStroke();
        image.setEnabled(false);
        image.updateBridge();
        busy = true;
        if (html != null) {
            html.load(requested, (bitmap, index, pages, text) -> {
                if (bitmap == null) previewFailed();
                else render.execute(() -> display(bitmap, index, pages, text));
            });
            return;
        }
        int width = Math.max(1, image.getWidth());
        int height = Math.max(1, image.getHeight());
        render.execute(() -> {
            try {
                if (note) {
                    display(null, Math.min(requested, count - 1), count, null);
                } else if (pdf != null) {
                    PdfPages.Page sheet = pdf.load(requested, width, height);
                    display(sheet.bitmap, sheet.index, sheet.count, null);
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
                    display(bitmap, 0, 1, null);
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
        if (isDestroyed() || isFinishing()) return;
        image.releaseCaches();
        busy = false;
        image.setEnabled(displayed);
        image.updateBridge();
        if (!displayed) progress.setText(label);
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void display(Bitmap bitmap, int index, int pages, String htmlText) {
        List<InkStore.Stroke> ink;
        List<InkStore.Mark> marks;
        try {
            ink = store.load(id, index);
            marks = store.marks(id, index);
        } catch (SQLException failure) {
            runOnUiThread(this::previewFailed);
            return;
        }
        runOnUiThread(() -> {
            if (isDestroyed() || isFinishing()) {
                if (pdf == null && bitmap != null) bitmap.recycle();
                return;
            }
            image.display(bitmap, index, ink, marks, focusMark);
            image.setEnabled(true);
            image.updateBridge();
            updateSaveStatus();
            if (!displayed) {
                // Let Android commit the new page and its ink before requesting GC16.
                image.postOnAnimation(() -> image.postDelayed(() -> {
                    if (visible == this && !isFinishing()) DirectInk.fullRefresh();
                }, 170));
            }
            displayed = true;
            page = index;
            count = pages;
            previous.setVisibility(page > 0 ? View.VISIBLE : View.INVISIBLE);
            next.setVisibility(page + 1 < pages ? View.VISIBLE : View.INVISIBLE);
            progress.setText((page + 1) + " / " + pages);
            if (visible == this) saveReading(true);
            busy = false;
            textGeneration++;
            if (textJob != null) textJob.cancel(false);
            textJob = null;
            if (html != null) loadText(htmlText);
            if (pdf != null && index + 1 < pages) {
                image.postDelayed(() -> {
                    if (visible == this && !busy && page == index && textJob == null) {
                        pdf.prepareNext(image, index + 1);
                    }
                }, 250);
            }
        });
    }

    void requestPdfText() {
        if (pdf != null && textJob == null) loadText(null);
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
        if (textJob != null) textJob.cancel(false);
        if (editor != null) editor.dismiss();
        if (html != null) html.close();
        if (pdf != null) render.execute(pdf::close);
        if (store != null) render.execute(store::close);
        super.onDestroy();
    }
}
