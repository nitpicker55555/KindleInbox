package fun.puzhen.paperinbox;

import android.graphics.RectF;
import java.util.*;
import org.json.*;

/** Characters and their positions on one rendered page. Units are fractions of page size. */
final class PageText {
    private static final class Glyph {
        final RectF box;
        final int start, end, line;

        Glyph(RectF box, int start, int end, int line) {
            this.box = box;
            this.start = start;
            this.end = end;
            this.line = line;
        }
    }

    static final class Selection {
        final List<RectF> lines;
        final String quote;

        Selection(List<RectF> lines, String quote) {
            this.lines = lines;
            this.quote = quote;
        }
    }

    private final List<Glyph> glyphs = new ArrayList<>();
    private final StringBuilder text = new StringBuilder();
    private boolean newline, space;

    void separator(boolean line) {
        newline |= line;
        space = true;
    }

    void add(String str, float x, float y, float right, float bottom) {
        if (str == null || str.isEmpty() || str.indexOf('\ufffd') >= 0) return;
        if (str.trim().isEmpty()) { separator(false); return; }
        RectF box = new RectF(x, y, right, bottom);
        if (!box.intersect(0, 0, 1, 1) || box.isEmpty()) return;
        int line = 0;
        if (!glyphs.isEmpty()) {
            Glyph previous = glyphs.get(glyphs.size() - 1);
            line = previous.line;
            float diff = Math.abs(previous.box.centerY() - box.centerY());
            float height = Math.max(previous.box.height(), box.height());
            // Wrapped HTML lines have separate highlight boxes but form one paragraph.
            if (newline || diff > height * .65f) line++;
            if (newline) text.append('\n');
            else if (space) text.append(' ');
        }
        newline = space = false;
        int start = text.length();
        text.append(str);
        glyphs.add(new Glyph(box, start, text.length(), line));
    }

    static PageText fromHtml(String data) {
        PageText page = new PageText();
        if (data == null) return page;
        try {
            JSONArray rows = new JSONArray(data);
            for (int i = 0; i < rows.length(); i++) {
                if (rows.isNull(i)) {
                    page.separator(true);
                    continue;
                }
                JSONArray g = rows.getJSONArray(i);
                page.add(g.getString(0), g.getInt(1) / 10000f, g.getInt(2) / 10000f,
                    g.getInt(3) / 10000f, g.getInt(4) / 10000f);
            }
        } catch (JSONException error) { return new PageText(); }
        return page;
    }

    int nearest(float x, float y, boolean starting) {
        int index = -1;
        float best = Float.MAX_VALUE;
        for (int i = 0; i < glyphs.size(); i++) {
            RectF box = glyphs.get(i).box;
            float dx = Math.max(0, Math.abs(x - box.centerX()) - box.width() / 2);
            float dy = Math.max(0, Math.abs(y - box.centerY()) - box.height() / 2);
            if (starting && (dx > .03f || dy > .5f * box.height())) continue;
            float distance = dx * dx + 9 * dy * dy;
            if (distance < best) { index = i; best = distance; }
            if (distance == 0) break;
        }
        return index;
    }

    Selection line(int anchor) {
        int start = anchor, end = anchor, number = glyphs.get(anchor).line;
        while (start > 0 && glyphs.get(start - 1).line == number) start--;
        while (end + 1 < glyphs.size() && glyphs.get(end + 1).line == number) end++;
        return range(start, end);
    }

    Selection range(int anchor, int cursor) {
        int start = Math.min(anchor, cursor), end = Math.max(anchor, cursor);
        ArrayList<RectF> lines = new ArrayList<>();
        int line = -1;
        for (int i = start; i <= end; i++) {
            Glyph g = glyphs.get(i);
            if (g.line != line) {
                lines.add(new RectF(g.box));
                line = g.line;
            } else lines.get(lines.size() - 1).union(g.box);
        }
        return new Selection(lines, text.substring(glyphs.get(start).start, glyphs.get(end).end));
    }
}
