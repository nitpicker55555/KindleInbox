package fun.puzhen.paperinbox;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import com.tom_roush.fontbox.cmap.CMapParser;
import com.tom_roush.fontbox.ttf.GlyphData;
import com.tom_roush.fontbox.ttf.GlyphTable;
import com.tom_roush.fontbox.ttf.TrueTypeFont;
import com.tom_roush.fontbox.ttf.WGL4Names;
import com.tom_roush.harmony.awt.geom.AffineTransform;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.cos.COSBase;
import com.tom_roush.pdfbox.cos.COSDictionary;
import com.tom_roush.pdfbox.cos.COSName;
import com.tom_roush.pdfbox.cos.COSStream;
import com.tom_roush.pdfbox.io.MemoryUsageSetting;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import com.tom_roush.pdfbox.pdmodel.PDPageTree;
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle;
import com.tom_roush.pdfbox.pdmodel.font.PDCIDFontType2;
import com.tom_roush.pdfbox.pdmodel.font.PDFont;
import com.tom_roush.pdfbox.pdmodel.font.PDSimpleFont;
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font;
import com.tom_roush.pdfbox.pdmodel.font.PDType1CFont;
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font;
import com.tom_roush.pdfbox.pdmodel.font.encoding.GlyphList;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import com.tom_roush.pdfbox.text.TextPosition;
import com.tom_roush.pdfbox.util.Matrix;
import com.tom_roush.pdfbox.util.Vector;
import java.io.*;
import java.text.Normalizer;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Share the PDF index between link extraction and the optional Type 1 overlay.
 * PDFBox documents are not thread safe. Only background workers enter this monitor. */
final class PdfText {
    private final Context context;
    private final File file;
    private PDDocument document;
    private boolean closed;

    PdfText(Context context, File file) {
        this.context = context;
        this.file = file;
    }

    private PDDocument document() throws IOException {
        if (closed) throw new IOException("Reader closed");
        if (document == null) document = open(context, file);
        return document;
    }

    synchronized void release() {
        if (document == null) return;
        try { document.close(); } catch (IOException ignored) { }
        document = null;
    }

    synchronized void close() {
        closed = true;
        release();
    }

    synchronized PdfLinks links(int index) {
        try {
            return PdfLinks.read(document(), index);
        } catch (OutOfMemoryError pressure) {
            release();
            PdfPages.trim();
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            // A damaged link layer must not prevent normal page turns.
        }
        return new PdfLinks();
    }

    private static PDDocument open(Context context, File file) throws IOException {
        PDFBoxResourceLoader.init(context.getApplicationContext());
        MemoryUsageSetting memory = MemoryUsageSetting.setupMixed(2L << 20);
        memory.setTempDir(context.getCacheDir());
        return PDDocument.load(file, memory);
    }

    static PageText read(Context context, File file, int page) {
        try {
            try (PDDocument document = open(context, file)) {
                if (!document.getCurrentAccessPermission().canExtractContent()) return new PageText();
                Strip strip = new Strip(page);
                strip.writeText(document, new StringWriter());
                if (strip.previous != null) strip.result.endFigureText();
                return strip.result;
            }
        } catch (OutOfMemoryError pressure) {
            PdfPages.trim();
            return new PageText();
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            return new PageText();
        }
    }

    // Preserve the platform renderer's images and charts. For old builds that drop
    // Type 1 letters, draw only the embedded outlines at their PDF coordinates.
    synchronized boolean restoreOutlines(int index, Bitmap target, boolean automatic) {
        try {
            PDPage page = document().getPage(index);
            if (automatic && !usesType1(page)) return false;
            PDRectangle box = page.getCropBox();
            Canvas canvas = new Canvas(target);
            int rotation = page.getRotation();
            boolean sideways = rotation == 90 || rotation == 270;
            canvas.translate(target.getWidth() / 2f, target.getHeight() / 2f);
            canvas.rotate(rotation);
            canvas.scale((sideways ? target.getHeight() : target.getWidth()) / box.getWidth(),
                -(sideways ? target.getWidth() : target.getHeight()) / box.getHeight());
            canvas.translate(-box.getLowerLeftX() - box.getWidth() / 2, -box.getLowerLeftY() - box.getHeight() / 2);
            Strip strip = new Strip(index);
            strip.canvas = canvas;
            strip.writeText(document, new StringWriter());
            return true;
        } catch (OutOfMemoryError pressure) {
            release();
            PdfPages.trim();
        } catch (IOException | RuntimeException | LinkageError unsupported) {
            // The native bitmap is already available.
        }
        return !automatic;
    }

    // Reading the raw resource dictionaries avoids loading hundreds of CJK font subsets
    // just to discover that none can be redrawn by the Type 1 overlay.
    private static boolean usesType1(PDPage page) {
        if (page.getResources() == null) return false;
        COSDictionary fonts = page.getResources().getCOSObject().getCOSDictionary(COSName.FONT);
        if (fonts == null) return false;
        for (COSName key : fonts.keySet()) {
            COSDictionary font = fonts.getCOSDictionary(key);
            if (font == null) continue;
            COSName type = font.getCOSName(COSName.SUBTYPE);
            if (!COSName.TYPE1.equals(type) && !COSName.MM_TYPE1.equals(type)) continue;
            COSDictionary descriptor = font.getCOSDictionary(COSName.FONT_DESC);
            if (descriptor != null && (descriptor.containsKey(COSName.FONT_FILE)
                    || descriptor.containsKey(COSName.FONT_FILE3))) return true;
        }
        return false;
    }

    private enum Mapping { PDF, LATIN, IMAGE }

    // Some vector figures contain a codespace but an empty ToUnicode table. PDFBox then
    // treats the font's glyph IDs as Unicode, even when the embedded font has no cmap.
    private static Mapping mapping(PDFont font) {
        if (!(font instanceof PDType0Font) || !font.isEmbedded()
                || !COSName.IDENTITY_H.equals(font.getCOSObject().getDictionaryObject(COSName.ENCODING))) {
            return Mapping.PDF;
        }
        PDType0Font composite = (PDType0Font) font;
        COSBase unicode = font.getCOSObject().getDictionaryObject(COSName.TO_UNICODE);
        if (!(unicode instanceof COSStream) || !(composite.getDescendantFont() instanceof PDCIDFontType2)) {
            return Mapping.PDF;
        }
        try {
            PDCIDFontType2 cid = (PDCIDFontType2) composite.getDescendantFont();
            TrueTypeFont ttf = cid.getTrueTypeFont();
            // Only inspect small mapping stubs. Avoid reparsing full CMaps on large PDFs.
            if (ttf.getTableMap().containsKey("cmap") || ((COSStream) unicode).getLength() > 4096) return Mapping.PDF;
            try (InputStream in = ((COSStream) unicode).createInputStream()) {
                if (new CMapParser().parse(in).hasUnicodeMappings()) return Mapping.PDF;
            }
            COSBase gid = cid.getCOSObject().getDictionaryObject(COSName.CID_TO_GID_MAP);
            if (gid != null && !COSName.IDENTITY.equals(gid)) return Mapping.IMAGE;
            return latinOrder(ttf) ? Mapping.LATIN : Mapping.IMAGE;
        } catch (IOException | RuntimeException invalidFont) {
            return Mapping.PDF;
        }
    }

    // Verify the standard TrueType Latin order using outlines before mapping GIDs 3–97
    // to printable ASCII. An unknown font is better selected as an image than guessed.
    private static boolean latinOrder(TrueTypeFont font) throws IOException {
        GlyphTable table = font.getGlyph();
        if (table == null || font.getNumberOfGlyphs() <= 97 || font.getAdvanceWidth(3) <= 0) return false;
        GlyphData space = table.getGlyph(3);
        GlyphData e = table.getGlyph(72), h = table.getGlyph(75), o = table.getGlyph(82), y = table.getGlyph(92);
        return (space == null || space.getNumberOfContours() == 0)
            && e != null && e.getNumberOfContours() == 2 && o != null && o.getNumberOfContours() == 2
            && h != null && h.getYMaximum() > o.getYMaximum() && y != null && y.getYMinimum() < -font.getUnitsPerEm() / 10;
    }

    private static String latinGlyph(TextPosition glyph) {
        int code = glyph.getCharacterCodes()[0];
        if (code >= 3 && code <= 97) return Character.toString((char) (' ' + code - 3));
        // Outside ASCII, only use the standard name for composite accented letters.
        // A low, wide three-dot glyph is an ellipsis in several monospaced subsets.
        try {
            PDType0Font composite = (PDType0Font) glyph.getFont();
            TrueTypeFont font = ((PDCIDFontType2) composite.getDescendantFont()).getTrueTypeFont();
            GlyphData shape = font.getGlyph().getGlyph(code);
            if (shape != null && shape.getNumberOfContours() == 3 && shape.getYMaximum() < font.getUnitsPerEm() / 5
                    && shape.getXMaximum() - shape.getXMinimum() > font.getUnitsPerEm() / 3) return "…";
            if (shape != null && shape.getNumberOfContours() < 0 && code >= 98 && code < WGL4Names.MAC_GLYPH_NAMES.length) {
                String value = GlyphList.getAdobeGlyphList().toUnicode(WGL4Names.MAC_GLYPH_NAMES[code]);
                if (value != null && Normalizer.normalize(value, Normalizer.Form.NFD).length() > 1) return value;
            }
        } catch (IOException | RuntimeException ignored) {
            // Preserve word boundaries when a single glyph cannot be recovered.
        }
        return " ";
    }

    private static final class Strip extends PDFTextStripper {
        final PageText result = new PageText();
        private final int page;
        private final Map<PDFont, Mapping> mappings = new IdentityHashMap<>();
        private TextPosition previous;
        private Canvas canvas;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path placed = new Path();

        Strip(int page) throws IOException {
            this.page = page;
            setSortByPosition(true);
            // processPages below bypasses the iterator that increments the page counter.
            setStartPage(0);
        }

        @Override protected void processPages(PDPageTree pages) throws IOException {
            processPage(pages.get(page));
        }

        @Override protected void showGlyph(Matrix text, PDFont font, int code, Vector advance) throws IOException {
            if (canvas == null) {
                super.showGlyph(text, font, code, advance);
                return;
            }
            if (!(font instanceof PDType1Font || font instanceof PDType1CFont) || !font.isEmbedded()
                    || !getGraphicsState().getTextState().getRenderingMode().isFill()) return;
            PDSimpleFont simple = (PDSimpleFont) font;
            Path glyph = simple.getPath(simple.getEncoding().getName(code));
            if (glyph == null || glyph.isEmpty()) return;
            AffineTransform position = text.createAffineTransform();
            position.concatenate(font.getFontMatrix().createAffineTransform());
            // Type 1 paths are shared by every occurrence. Transform into a separate path.
            glyph.transform(position.toMatrix(), placed);
            canvas.drawPath(placed, fill);
        }

        @Override protected void processTextPosition(TextPosition glyph) {
            Mapping mapping = mappings.computeIfAbsent(glyph.getFont(), PdfText::mapping);
            if (mapping == Mapping.PDF) {
                super.processTextPosition(glyph);
            } else if (mapping == Mapping.LATIN) {
                // Drawing order keeps each figure panel together. Sorting all panels by
                // baseline would combine unrelated columns into one selected sentence.
                if (previous != null) {
                    float gap = glyph.getX() - previous.getEndX();
                    float em = Math.max(previous.getYScale(), glyph.getYScale());
                    if (Math.abs(glyph.getY() - previous.getY()) > em * .45f || gap > em * 1.5f || gap < -em) {
                        result.separator(true);
                    } else if (gap > em * .25f) result.separator(false);
                }
                add(glyph, latinGlyph(glyph));
                previous = glyph;
            } else if (previous != null) {
                result.separator(false);
            }
        }

        @Override protected void writeString(String text, List<TextPosition> glyphs) {
            if (previous != null) {
                result.endFigureText();
                previous = null;
            }
            for (TextPosition glyph : glyphs) {
                String value = glyph.getUnicode();
                if (value != null && !value.isEmpty() && value.charAt(0) >= '\ufb00' && value.charAt(0) <= '\ufb06') {
                    value = Normalizer.normalize(value, Normalizer.Form.NFKC);
                }
                add(glyph, value);
            }
        }

        private void add(TextPosition glyph, String value) {
            boolean landscape = glyph.getRotation() % 180 != 0;
            float w = landscape ? glyph.getPageHeight() : glyph.getPageWidth();
            float h = landscape ? glyph.getPageWidth() : glyph.getPageHeight();
            // PDF text coordinates use the baseline, while InkView uses the ink bounds.
            float height = Math.max(glyph.getHeight(), glyph.getFontSizeInPt() * .8f);
            result.add(value, glyph.getX() / w, (glyph.getY() - height) / h,
                (glyph.getX() + glyph.getWidth()) / w, (glyph.getY() + height * .25f) / h);
        }

        @Override protected void writeWordSeparator() { result.separator(false); }
        @Override protected void writeLineSeparator() { result.separator(true); }
    }
}
