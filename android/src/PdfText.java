package fun.puzhen.paperinbox;

import android.content.Context;
import com.tom_roush.fontbox.cmap.CMapParser;
import com.tom_roush.fontbox.ttf.GlyphData;
import com.tom_roush.fontbox.ttf.GlyphTable;
import com.tom_roush.fontbox.ttf.TrueTypeFont;
import com.tom_roush.fontbox.ttf.WGL4Names;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.cos.COSBase;
import com.tom_roush.pdfbox.cos.COSName;
import com.tom_roush.pdfbox.cos.COSStream;
import com.tom_roush.pdfbox.io.MemoryUsageSetting;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPageTree;
import com.tom_roush.pdfbox.pdmodel.font.PDCIDFontType2;
import com.tom_roush.pdfbox.pdmodel.font.PDFont;
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font;
import com.tom_roush.pdfbox.pdmodel.font.encoding.GlyphList;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import com.tom_roush.pdfbox.text.TextPosition;
import java.io.*;
import java.text.Normalizer;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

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

        Strip(int page) throws IOException {
            this.page = page;
            setSortByPosition(true);
            // processPages below bypasses the iterator that increments the page counter.
            setStartPage(0);
        }

        @Override protected void processPages(PDPageTree pages) throws IOException {
            processPage(pages.get(page));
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
