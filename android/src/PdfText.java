package fun.puzhen.paperinbox;

import android.content.Context;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.io.MemoryUsageSetting;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPageTree;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import com.tom_roush.pdfbox.text.TextPosition;
import java.io.*;
import java.util.List;

/** Only open PDFBox for a selection. Keep just the current page's glyphs afterwards. */
final class PdfText {
    static PageText read(Context context, File file, int page) {
        try {
            PDFBoxResourceLoader.init(context.getApplicationContext());
            MemoryUsageSetting memory = MemoryUsageSetting.setupMixed(2L << 20);
            memory.setTempDir(context.getCacheDir());
            try (PDDocument document = PDDocument.load(file, memory)) {
                if (!document.getCurrentAccessPermission().canExtractContent()) return new PageText();
                Strip strip = new Strip(page);
                strip.writeText(document, new StringWriter());
                return strip.result;
            }
        } catch (OutOfMemoryError pressure) {
            PdfPages.trim();
            return new PageText();
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            return new PageText();
        }
    }

    private static final class Strip extends PDFTextStripper {
        final PageText result = new PageText();
        private final int page;

        Strip(int page) throws IOException {
            this.page = page;
            setSortByPosition(true);
            // processPages below bypasses the iterator that increments the page counter.
            setStartPage(0);
        }

        @Override protected void processPages(PDPageTree pages) throws IOException {
            processPage(pages.get(page));
        }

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
}
