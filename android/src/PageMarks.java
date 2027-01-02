package fun.puzhen.paperinbox;

import android.graphics.*;
import java.util.*;

/** Prefer selectable text. A picture or scanned region can still be marked by area. */
final class PageMarks {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private List<InkStore.Mark> marks = Collections.emptyList();
    private long focus;
    private float startX, startY;
    private RectF line;
    PageText.Selection selection;
    PageText text;
    private int anchor, cursor;

    void display(List<InkStore.Mark> marks, long focus) {
        this.marks = marks;
        this.focus = focus;
        selection = null;
        text = null;
    }

    InkStore.Mark at(float x, float y) {
        InkStore.Mark hit = null;
        for (InkStore.Mark mark : marks) {
            for (RectF region : mark.regions) {
                if (!region.contains(x, y)) continue;
                if (mark.id == focus) return mark;
                if (hit == null) hit = mark;
            }
        }
        return hit;
    }

    void replace(InkStore.Mark previous, InkStore.Mark next) {
        marks.remove(previous);
        if (next != null) marks.add(0, next);
        focus = next == null ? 0 : next.id;
    }

    void draw(Canvas canvas, RectF page) {
        for (InkStore.Mark mark : marks) {
            for (int i = 0; i < mark.regions.size(); i++) {
                draw(canvas, page, mark.regions.get(i), mark.id == focus, i == 0 && !mark.comment.isEmpty());
            }
        }
        if (selection != null) for (RectF region : selection.lines) draw(canvas, page, region, true, false);
    }

    private void draw(Canvas canvas, RectF page, RectF area, boolean active, boolean comment) {
        box.set(page.left + area.left * page.width(), page.top + area.top * page.height(),
            page.left + area.right * page.width(), page.top + area.bottom * page.height());
        paint.setColor(0x35000000);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRect(box, paint);
        paint.setColor(Color.BLACK);
        float stroke = Math.max(2, page.width() / 480);
        paint.setStrokeWidth(stroke);
        paint.setStyle(Paint.Style.STROKE);
        if (active) canvas.drawRect(box, paint);
        else canvas.drawLine(box.left, box.bottom, box.right, box.bottom, paint);
        if (comment) {
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(box.right - 3 * stroke, box.top + 3 * stroke, 3 * stroke, paint);
        }
    }

    void begin(Bitmap image, float x, float y) {
        startX = x;
        startY = y;
        anchor = text.nearest(x, y, true);
        cursor = -1;
        if (anchor >= 0) {
            selection = text.line(anchor);
            return;
        }
        // Find the nearest gaps above and below the touched line. A graphic or
        // empty area still gets a usable initial rectangle for drag selection.
        int w = image.getWidth(), h = image.getHeight();
        int radius = Math.max(2, Math.min(w / 24, h / 12));
        int top = Math.max(0, (int) (h * y) - radius);
        int bottom = Math.min(h, (int) (h * y) + radius + 1);
        int[] pixels = new int[w];
        boolean[] ink = new boolean[bottom - top];
        int nearest = -1, center = Math.min(ink.length - 1, (int) (h * y) - top);
        int left = Math.max(0, (int) (w * x) - w / 8);
        int right = Math.min(w, (int) (w * x) + w / 8 + 1);
        for (int i = 0; i < ink.length; i++) {
            image.getPixels(pixels, 0, w, 0, top + i, w, 1);
            for (int col = left; col < right; col++) {
                if (Color.green(pixels[col]) < 175) {
                    ink[i] = true;
                    if (nearest < 0 || Math.abs(i - center) < Math.abs(nearest - center)) nearest = i;
                    break;
                }
            }
        }
        int first = nearest, last = nearest;
        while (first > 0 && ink[first - 1]) first--;
        while (last >= 0 && last + 1 < ink.length && ink[last + 1]) last++;
        if (nearest < 0 || last - first > radius || last - first < 2) {
            first = center - radius / 3;
            last = center + radius / 3;
        }
        int y1 = Math.max(0, top + first - 3), y2 = Math.min(h, top + last + 4);
        int x1 = w, x2 = 0;
        for (int row = y1; row < y2; row++) {
            image.getPixels(pixels, 0, w, 0, row, w, 1);
            for (int col = 0; col < w; col++) {
                if (Color.green(pixels[col]) >= 175) continue;
                x1 = Math.min(x1, col);
                x2 = Math.max(x2, col + 1);
            }
        }
        if (x1 >= x2) { x1 = 0; x2 = w; }
        line = new RectF(Math.max(0, x1 - w / 100) / (float) w, y1 / (float) h,
            Math.min(w, x2 + w / 100) / (float) w, y2 / (float) h);
        selection = new PageText.Selection(Collections.singletonList(new RectF(line)), "");
    }

    void drag(float x, float y) {
        if (cursor == -1 && Math.abs(x - startX) < .012f && Math.abs(y - startY) < .008f) return;
        if (anchor >= 0) {
            int end = text.nearest(x, y, false);
            if (end != cursor) {
                cursor = end;
                selection = text.range(anchor, cursor);
            }
            return;
        }
        RectF area = selection.lines.get(0);
        area.set(Math.max(0, Math.min(startX, x) - .006f), Math.max(0, Math.min(line.top, y - line.height() / 2)),
            Math.min(1, Math.max(startX, x) + .006f), Math.min(1, Math.max(line.bottom, y + line.height() / 2)));
        if (area.width() < .03f) {
            area.left = line.left;
            area.right = line.right;
        }
    }

    static Bitmap excerpt(Bitmap image, RectF area) {
        Rect src = new Rect((int) (area.left * image.getWidth()), (int) (area.top * image.getHeight()),
            (int) Math.ceil(area.right * image.getWidth()), (int) Math.ceil(area.bottom * image.getHeight()));
        // Keep small labels legible while bounding bitmap and SQLite preview sizes.
        float scale = Math.min(1, Math.min(1024f / src.width(), 1024f / src.height()));
        int w = Math.max(1, Math.round(src.width() * scale));
        int h = Math.max(1, Math.round(src.height() * scale));
        Bitmap preview = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
        new Canvas(preview).drawBitmap(image, src, new Rect(0, 0, w, h), new Paint(Paint.FILTER_BITMAP_FLAG));
        return preview;
    }
}
