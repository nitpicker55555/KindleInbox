package fun.puzhen.paperinbox;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** The view owns its background. One additional buffer can hold a prepared page. */
final class PdfPages implements Closeable {
    static final class Page {
        final Bitmap bitmap;
        final int index, count;
        final String key;
        final boolean compatible;

        Page(Bitmap bitmap, int index, int count, String key, boolean compatible) {
            this.compatible = compatible;
            this.bitmap = bitmap;
            this.index = index;
            this.count = count;
            this.key = key;
        }
    }

    private static final long PAGE_BYTES = Math.min(22L << 20, Runtime.getRuntime().maxMemory() / 6);
    private static final long SMALL_PAGE_BYTES = PAGE_BYTES / 3;
    // Only the latest pending preview matters when a batch arrives offline.
    private static final ThreadPoolExecutor warmer = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.DiscardOldestPolicy());
    private static final Object raster = new Object();
    // Never wait for rasterization on the UI thread. Transfer exclusive ownership
    // of the spare under the class lock, and invalidate in-flight previews on trim.
    private static Page spare;
    private static volatile long generation;
    private static volatile long limitedUntil;
    private final Context context;
    private enum Mode { AUTO, ON, OFF }
    private volatile Mode mode;
    private volatile boolean compatible;
    final PdfText metadata;
    private final File file;
    private PdfRenderer document;
    private String identity;
    private boolean closed;

    PdfPages(Context context, File file) {
        this.file = file;
        this.context = context.getApplicationContext();
        metadata = new PdfText(this.context, file);
        String key = "pdf_compat_" + file.getParentFile().getName();
        if (Delivery.prefs(context).contains(key)) {
            mode = Delivery.prefs(context).getBoolean(key, false) ? Mode.ON : Mode.OFF;
        } else {
            mode = android.os.Build.VERSION.SDK_INT <= 25 && file.length() <= (16L << 20) ? Mode.AUTO : Mode.OFF;
        }
        compatible = mode == Mode.ON;
    }

    boolean compatible() { return compatible; }

    void toggleRenderer() {
        compatible = !compatible;
        mode = compatible ? Mode.ON : Mode.OFF;
        Delivery.prefs(context).edit().putBoolean("pdf_compat_" + file.getParentFile().getName(), compatible).apply();
        clear();
    }

    static boolean supports(File file) {
        return file != null && file.getName().toLowerCase(Locale.US).endsWith(".pdf");
    }

    static synchronized void clear() {
        generation++;
        warmer.getQueue().clear();
        spare = null;
    }

    static synchronized void trim() {
        limitedUntil = SystemClock.uptimeMillis() + 60000;
        clear();
    }

    static boolean limited() {
        Runtime vm = Runtime.getRuntime();
        long available = vm.maxMemory() - vm.totalMemory() + vm.freeMemory();
        return SystemClock.uptimeMillis() < limitedUntil || available < 2 * PAGE_BYTES + (8L << 20);
    }

    static synchronized void offerBuffer(Bitmap bitmap) {
        // Even in low-memory mode, alternate two small buffers instead of
        // allocating a fresh bitmap on every turn and waiting for GC.
        if (spare != null || (limited() && bitmap.getAllocationByteCount() > SMALL_PAGE_BYTES)) return;
        spare = new Page(bitmap, -1, 0, null, false);
    }

    static void prepare(Context context, File file, int page) {
        if (!supports(file)) return;
        DisplayMetrics screen = context.getResources().getDisplayMetrics();
        int height = screen.heightPixels - Math.round(48 * screen.density);
        new PdfPages(context, file).prepare(context, page, screen.widthPixels, height, true);
    }

    void prepareNext(InkView view, int page) {
        prepare(view.getContext(), page, view.getWidth(), view.getHeight(), false);
    }

    private void prepare(Context context, int page, int width, int height, boolean standalone) {
        if (limited()) return;
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        long token = generation;
        warmer.execute(() -> {
            try {
                ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
                manager.getMemoryInfo(memory);
                if (memory.lowMemory || memory.availMem < memory.threshold + 2 * PAGE_BYTES) {
                    trim();
                    return;
                }
                synchronized (raster) {
                    if (closed || token != generation || limited()) return;
                    Page pageImage = render(page, width, height, PAGE_BYTES);
                    synchronized (PdfPages.class) {
                        if (token == generation && !limited()) spare = pageImage;
                    }
                }
            } catch (OutOfMemoryError pressure) {
                trim();
            } catch (IOException | RuntimeException ignored) {
                // An unsupported or encrypted PDF still belongs in the inbox.
            } finally {
                if (standalone) close();
            }
        });
    }

    Page load(int requested, int width, int height) throws IOException {
        synchronized (raster) {
            Page page;
            try {
                page = render(requested, width, height, limited() ? SMALL_PAGE_BYTES : PAGE_BYTES);
            } catch (OutOfMemoryError pressure) {
                metadata.release();
                trim();
                page = render(requested, width, height, SMALL_PAGE_BYTES / 2);
            }
            // Only a displayed page, never a speculative render, updates the toolbar.
            compatible = page.compatible;
            return page;
        }
    }

    private Page render(int requested, int width, int height, long budget) throws IOException {
        if (identity == null) identity = file.getPath() + ":" + file.length() + ":" + file.lastModified();
        Mode selected = mode;
        String key = identity + ":" + width + ":" + (height > width) + ":" + requested + ":" + selected;
        Page buffer;
        synchronized (PdfPages.class) {
            buffer = spare;
            spare = null;
        }
        if (buffer != null && buffer.bitmap.getAllocationByteCount() > budget) buffer = null;
        if (buffer != null && key.equals(buffer.key)) return buffer;
        if (document == null) {
            ParcelFileDescriptor fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
            try {
                document = new PdfRenderer(fd);
            } catch (IOException | RuntimeException | OutOfMemoryError failure) {
                fd.close();
                throw failure;
            }
        }
        int count = document.getPageCount();
        if (count == 0) throw new IOException("PDF has no pages");
        int index = Math.min(requested, count - 1);
        try (PdfRenderer.Page sheet = document.openPage(index)) {
            double fit = Math.min((double) width / sheet.getWidth(), (double) height / sheet.getHeight());
            double limit = Math.sqrt(budget / (4.0 * sheet.getWidth() * sheet.getHeight()));
            int w = Math.max(1, (int) Math.min(Math.round(sheet.getWidth() * fit), sheet.getWidth() * limit));
            int h = Math.max(1, (int) Math.min(Math.round(sheet.getHeight() * fit), sheet.getHeight() * limit));
            Bitmap bitmap = buffer == null ? null : buffer.bitmap;
            if (bitmap == null || bitmap.getAllocationByteCount() < 4L * w * h) {
                bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            } else if (bitmap.getWidth() != w || bitmap.getHeight() != h) {
                bitmap.reconfigure(w, h, Bitmap.Config.ARGB_8888);
            }
            bitmap.eraseColor(Color.WHITE);
            sheet.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            boolean useCompatibility = selected != Mode.OFF && metadata.restoreOutlines(index, bitmap, selected == Mode.AUTO);
            if (useCompatibility) darken(bitmap);
            return new Page(bitmap, index, count, key, useCompatibility);
        }
    }

    private static void darken(Bitmap bitmap) {
        // Increase contrast on thin antialiased strokes while retaining the paper white.
        Paint paint = new Paint();
        paint.setColorFilter(new android.graphics.ColorMatrixColorFilter(new float[]{
            1.5f, 0, 0, 0, -127.5f, 0, 1.5f, 0, 0, -127.5f,
            0, 0, 1.5f, 0, -127.5f, 0, 0, 0, 1, 0
        }));
        new Canvas(bitmap).drawBitmap(bitmap, 0, 0, paint);
    }

    @Override public void close() {
        synchronized (raster) {
            closed = true;
            metadata.close();
            if (document != null) document.close();
            document = null;
        }
    }
}
