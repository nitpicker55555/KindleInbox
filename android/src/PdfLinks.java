package fun.puzhen.paperinbox;

import android.content.Context;
import android.graphics.RectF;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle;
import com.tom_roush.pdfbox.pdmodel.interactive.action.*;
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.*;
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.*;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Only page navigation is actionable. No PDF objects or external addresses survive parsing. */
final class PdfLinks {
    static final int BACK = -1;
    private static final class Link {
        final RectF bounds;
        final int target;

        Link(RectF bounds, int target) {
            this.bounds = bounds;
            this.target = target;
        }
    }
    private final List<Link> entries = new ArrayList<>();

    Integer at(float x, float y) {
        for (int i = entries.size() - 1; i >= 0; i--) {
            Link link = entries.get(i);
            if (link.bounds.contains(x, y)) return link.target;
        }
        return null;
    }

    static PdfLinks read(Context context, File file, int index) {
        PdfLinks links = new PdfLinks();
        try (PDDocument doc = PdfText.open(context, file)) {
            PDPage page = doc.getPage(index);
            PDRectangle crop = page.getCropBox();
            if (crop.getWidth() <= 0 || crop.getHeight() <= 0) return links;
            for (PDAnnotation annotation : page.getAnnotations()) {
                try {
                    if (!(annotation instanceof PDAnnotationLink || annotation instanceof PDAnnotationWidget)
                            || annotation.isHidden() || annotation.isNoView() || annotation.isInvisible()) continue;
                    PDRectangle rect = annotation.getRectangle();
                    if (rect == null) continue;
                    RectF bounds = bounds(rect, crop, page.getRotation());
                    if (!bounds.intersect(0, 0, 1, 1)) continue;
                    int target = destination(annotation, doc, index);
                    // Consume disabled links without also turning the page.
                    links.entries.add(new Link(bounds, target));
                } catch (IOException | RuntimeException malformed) {
                    // One broken annotation should not disable the other buttons.
                }
            }
        } catch (OutOfMemoryError pressure) {
            PdfPages.trim();
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            // Page rendering and ordinary navigation work independently of the link layer.
        }
        return links;
    }

    private static int destination(PDAnnotation annotation, PDDocument doc, int index) throws IOException {
        PDAction action;
        PDDestination dest = null;
        if (annotation instanceof PDAnnotationLink) {
            PDAnnotationLink link = (PDAnnotationLink) annotation;
            action = link.getAction();
            if (action == null) dest = link.getDestination();
        } else {
            PDAnnotationWidget button = (PDAnnotationWidget) annotation;
            action = button.getAction();
            if (action == null && button.getActions() != null) action = button.getActions().getU();
        }
        if (action instanceof PDActionNamed) {
            String name = ((PDActionNamed) action).getN();
            if ("GoBack".equals(name)) return BACK;
            if ("FirstPage".equals(name)) return 0;
            if ("LastPage".equals(name)) return doc.getNumberOfPages() - 1;
            if ("NextPage".equals(name)) return Math.min(index + 1, doc.getNumberOfPages() - 1);
            if ("PrevPage".equals(name)) return Math.max(0, index - 1);
        }
        if (action instanceof PDActionGoTo) dest = ((PDActionGoTo) action).getDestination();
        if (dest instanceof PDNamedDestination) {
            dest = doc.getDocumentCatalog().findNamedDestinationPage((PDNamedDestination) dest);
        }
        if (dest instanceof PDPageDestination) {
            int page = ((PDPageDestination) dest).retrievePageNumber();
            if (page >= 0 && page < doc.getNumberOfPages()) return page;
        }
        return index;
    }

    // PDF uses a bottom-left origin. InkView uses the rotated, cropped paper with a top-left origin.
    private static RectF bounds(PDRectangle rect, PDRectangle crop, int rotation) {
        float left = (rect.getLowerLeftX() - crop.getLowerLeftX()) / crop.getWidth();
        float right = (rect.getUpperRightX() - crop.getLowerLeftX()) / crop.getWidth();
        float top = (crop.getUpperRightY() - rect.getUpperRightY()) / crop.getHeight();
        float bottom = (crop.getUpperRightY() - rect.getLowerLeftY()) / crop.getHeight();
        switch (rotation) {
            case 90: return new RectF(1 - bottom, left, 1 - top, right);
            case 180: return new RectF(1 - right, 1 - bottom, 1 - left, 1 - top);
            case 270: return new RectF(top, 1 - right, bottom, 1 - left);
            default: return new RectF(left, top, right, bottom);
        }
    }
}
