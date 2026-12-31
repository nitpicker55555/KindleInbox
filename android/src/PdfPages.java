package fun.puzhen.paperinbox;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import android.util.DisplayMetrics;
import android.util.LruCache;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Cache only page backgrounds. Always reload the user's editable ink separately. */
final class PdfPages implements Closeable {
    static final class Page {
        final Bitmap bitmap;
        final int index, count;

        Page(Bitmap bitmap, int index, int count) {
            this.bitmap = bitmap;
            this.index = index;
            this.count = count;
        }
    }

    private static final int LIMIT = (int) Math.min(64L << 20, Runtime.getRuntime().maxMemory() / 5);
    private static final LruCache<String, Page> cache = new LruCache<String, Page>(LIMIT) {
        @Override protected int sizeOf(String key, Page page) { return page.bitmap.getAllocationByteCount(); }
    };
    // Only the latest pending preview matters when a batch arrives offline.
    private static final ThreadPoolExecutor warmer = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.DiscardOldestPolicy());
    private static final Object raster = new Object();
    private final File file;
    private PdfRenderer document;
    private String identity;

    PdfPages(File file) { this.file = file; }

    static boolean supports(File file) {
        return file != null && file.getName().toLowerCase(Locale.US).endsWith(".pdf");
    }

    static void prepare(Context context, File file, int page) {
        if (!supports(file)) return;
        DisplayMetrics screen = context.getResources().getDisplayMetrics();
        int width = screen.widthPixels;
        int height = screen.heightPixels - Math.round(48 * screen.density);
        warmer.execute(() -> {
            try (PdfPages pages = new PdfPages(file)) {
                pages.load(page, width, height);
            } catch (IOException | RuntimeException ignored) {
                // An unsupported or encrypted PDF still belongs in the inbox.
            }
        });
    }

    Page load(int requested, int width, int height) throws IOException {
        if (identity == null) identity = file.getPath() + ":" + file.length() + ":" + file.lastModified();
        String key = identity + ":" + width + ":" + (height > width) + ":" + requested;
        Page cached = cache.get(key);
        if (cached != null) return cached;
        // Opening a newly delivered PDF may race its first-page preparation.
        synchronized (raster) {
            cached = cache.get(key);
            if (cached != null) return cached;
            if (document == null) {
                ParcelFileDescriptor fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
                try {
                    document = new PdfRenderer(fd);
                } catch (IOException | RuntimeException failure) {
                    fd.close();
                    throw failure;
                }
            }
            int count = document.getPageCount();
            if (count == 0) throw new IOException("PDF 没有页面");
            int index = Math.min(requested, count - 1);
            try (PdfRenderer.Page sheet = document.openPage(index)) {
                float scale = Math.min((float) width / sheet.getWidth(), (float) height / sheet.getHeight());
                Bitmap bitmap = Bitmap.createBitmap(Math.max(1, Math.round(sheet.getWidth() * scale)),
                    Math.max(1, Math.round(sheet.getHeight() * scale)), Bitmap.Config.ARGB_8888);
                bitmap.eraseColor(Color.WHITE);
                sheet.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                Page page = new Page(bitmap, index, count);
                if (bitmap.getAllocationByteCount() <= LIMIT) cache.put(key, page);
                return page;
            }
        }
    }

    @Override public void close() {
        if (document != null) document.close();
        document = null;
    }
}
