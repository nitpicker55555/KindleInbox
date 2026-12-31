package fun.puzhen.paperinbox;

import android.content.Context;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.io.MemoryUsageSetting;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import com.tom_roush.pdfbox.text.TextPosition;
import java.io.*;
import java.util.List;

/** Extract text independently of PdfRenderer, which remains the fast path for display. */
final class PdfText implements Closeable {
    private final Context context;
    private final File file;
    private PDDocument document;

    PdfText(Context context, File file) {
        this.context = context.getApplicationContext();
        this.file = file;
    }

    PageText read(int page) {
        try {
            if (document == null) {
                PDFBoxResourceLoader.init(context);
                MemoryUsageSetting memory = MemoryUsageSetting.setupMixed(8L << 20);
                memory.setTempDir(context.getCacheDir());
                document = PDDocument.load(file, memory);
            }
            if (!document.getCurrentAccessPermission().canExtractContent()) return new PageText();
            Strip strip = new Strip();
            strip.setSortByPosition(true);
            strip.setStartPage(page + 1);
            strip.setEndPage(page + 1);
            strip.writeText(document, new StringWriter());
            return strip.result;
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            return new PageText();
        }
    }

    private static final class Strip extends PDFTextStripper {
        final PageText result = new PageText();
        Strip() throws IOException { super(); }

        @Override protected void writeString(String text, List<TextPosition> glyphs) {
            for (TextPosition glyph : glyphs) {
                boolean landscape = glyph.getRotation() % 180 != 0;
                float w = landscape ? glyph.getPageHeight() : glyph.getPageWidth();
                float h = landscape ? glyph.getPageWidth() : glyph.getPageHeight();
                // PDF text coordinates use the baseline, while InkView uses the ink bounds.
                float height = Math.max(glyph.getHeight(), glyph.getFontSizeInPt() * .8f);
                result.add(glyph.getUnicode(), glyph.getX() / w, (glyph.getY() - height) / h,
                    (glyph.getX() + glyph.getWidth()) / w, (glyph.getY() + height * .25f) / h);
            }
        }

        @Override protected void writeWordSeparator() { result.separator(false); }
        @Override protected void writeLineSeparator() { result.separator(true); }
    }

    @Override public void close() {
        if (document == null) return;
        try { document.close(); } catch (IOException ignored) { }
        document = null;
    }
}
