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
    private int figureEnd;

    // Recovered figure labels arrive in drawing order before the regular PDF text.
    void endFigureText() {
        figureEnd = glyphs.size();
        separator(true);
    }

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
        Glyph first = glyphs.get(start), last = glyphs.get(end);
        if (end < figureEnd && first.line != last.line) return figureRange(start, end);
        ArrayList<RectF> lines = new ArrayList<>();
        int line = -1;
        for (int i = start; i <= end; i++) {
            Glyph g = glyphs.get(i);
            if (g.line != line) {
                lines.add(new RectF(g.box));
                line = g.line;
            } else lines.get(lines.size() - 1).union(g.box);
        }
        return new Selection(lines, text.substring(first.start, last.end));
    }

    // A diagram can paint a caption above its panel after drawing all the rows.
    // Exclude those detours, keeping the highlight rectangles and quoted text in sync.
    private Selection figureRange(int start, int end) {
        ArrayList<RectF> lines = new ArrayList<>();
        StringBuilder quote = new StringBuilder();
        // Use full endpoint lines so that short lines in the same panel are still included.
        int left = start, right = end;
        while (left > 0 && glyphs.get(left - 1).line == glyphs.get(start).line) left--;
        while (right + 1 < figureEnd && glyphs.get(right + 1).line == glyphs.get(end).line) right++;
        RectF bounds = new RectF(glyphs.get(left).box);
        bounds.union(glyphs.get(right).box);
        bounds.union(glyphs.get(start).box);
        bounds.union(glyphs.get(end).box);
        for (int i = start; i <= end;) {
            Glyph first = glyphs.get(i);
            RectF row = new RectF(first.box);
            int last = i;
            while (last < end && glyphs.get(last + 1).line == first.line) {
                row.union(glyphs.get(++last).box);
            }
            boolean inside = row.centerY() >= bounds.top && row.centerY() <= bounds.bottom
                && row.right >= bounds.left && row.left <= bounds.right;
            if (i == start || last == end || inside) {
                if (quote.length() > 0) quote.append('\n');
                quote.append(text, first.start, glyphs.get(last).end);
                lines.add(row);
            }
            i = last + 1;
        }
        return new Selection(lines, quote.toString());
    }
}
