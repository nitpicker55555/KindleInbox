package fun.puzhen.paperinbox;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.graphics.Path;
import android.graphics.RectF;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Editable ink in page coordinates, independent of the preview resolution. */
final class InkStore extends SQLiteOpenHelper {
    // Finish pending writes before closing a reader or deleting its document.
    static final ExecutorService worker = Executors.newSingleThreadExecutor();
    static final float WIDTH = 1000f;

    static final class Stroke {
        long id;
        final float width;
        private float[] points = new float[64];
        private int length;
        final Path path = new Path();
        private final RectF bounds = new RectF();

        Stroke(float width) { this.width = width; }

        void add(float x, float y) {
            if (length == points.length) points = Arrays.copyOf(points, length * 2);
            points[length++] = x;
            points[length++] = y;
            if (length == 2) {
                bounds.set(x, y, x, y);
                path.moveTo(x, y);
                path.lineTo(x + 0.01f, y);
            } else {
                bounds.union(x, y);
                path.lineTo(x, y);
            }
        }

        boolean touches(float x, float y, float radius) {
            radius += width / 2;
            if (x + radius < bounds.left || x - radius > bounds.right ||
                    y + radius < bounds.top || y - radius > bounds.bottom) return false;
            for (int i = 0; i < length; i += 2) {
                float ax = points[Math.max(0, i - 2)];
                float ay = points[Math.max(0, i - 2) + 1];
                float dx = points[i] - ax, dy = points[i + 1] - ay;
                float norm = dx * dx + dy * dy;
                float t = norm == 0 ? 0 : ((x - ax) * dx + (y - ay) * dy) / norm;
                t = Math.min(1, Math.max(0, t));
                float ex = ax + dx * t - x, ey = ay + dy * t - y;
                if (ex * ex + ey * ey <= radius * radius) return true;
            }
            return false;
        }

        byte[] encode() {
            ByteBuffer data = ByteBuffer.allocate(length * 4);
            data.asFloatBuffer().put(points, 0, length);
            return data.array();
        }
    }

    InkStore(Context context) {
        super(context, "handwriting.db", null, 7);
        setWriteAheadLoggingEnabled(true);
    }

    @Override public void onConfigure(SQLiteDatabase db) {
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE ink (id INTEGER PRIMARY KEY, document TEXT NOT NULL, page INTEGER NOT NULL, points BLOB NOT NULL, width REAL NOT NULL DEFAULT 2.7, zoom INTEGER NOT NULL DEFAULT 100)");
        db.execSQL("CREATE INDEX by_page ON ink(document, page)");
        createMarks(db);
        createTurns(db);
    }

    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {
        if (from < 2) db.execSQL("ALTER TABLE ink ADD COLUMN width REAL NOT NULL DEFAULT 2.7");
        if (from < 3) createMarks(db);
        else if (from < 4) {
            db.execSQL("ALTER TABLE marks ADD COLUMN quote TEXT NOT NULL DEFAULT ''");
            db.execSQL("ALTER TABLE marks ADD COLUMN regions BLOB");
        }
        if (from < 6) createTurns(db);
        // Earlier layouts always used 100%. Old ink and highlights keep those coordinates.
        if (from < 7) {
            db.execSQL("ALTER TABLE ink ADD COLUMN zoom INTEGER NOT NULL DEFAULT 100");
            if (from >= 3) db.execSQL("ALTER TABLE marks ADD COLUMN zoom INTEGER NOT NULL DEFAULT 100");
        }
        if (from == 5) {
            db.execSQL("INSERT INTO ai_turns(mark,question,answer) SELECT id,'',ai_reply FROM marks WHERE ai_reply IS NOT NULL");
            db.execSQL("UPDATE marks SET ai_reply=NULL");
        }
    }

    private void createMarks(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE marks (id INTEGER PRIMARY KEY AUTOINCREMENT, document TEXT NOT NULL, "
            + "page INTEGER NOT NULL, x1 REAL NOT NULL, y1 REAL NOT NULL, x2 REAL NOT NULL, y2 REAL NOT NULL, "
            + "comment TEXT NOT NULL, preview BLOB NOT NULL, updated INTEGER NOT NULL, "
            + "quote TEXT NOT NULL DEFAULT '', regions BLOB, zoom INTEGER NOT NULL DEFAULT 100)");
        db.execSQL("CREATE INDEX marks_by_page ON marks(document, page)");
    }

    private void createTurns(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE ai_turns (id INTEGER PRIMARY KEY, mark INTEGER NOT NULL REFERENCES marks(id) "
            + "ON DELETE CASCADE, question TEXT NOT NULL, answer TEXT NOT NULL)");
        db.execSQL("CREATE INDEX turns_by_mark ON ai_turns(mark, id)");
    }

    // Bounds are fractions of the original page, never screen or toolbar coordinates.
    static final class Mark {
        final long id;
        final String document, comment, quote;
        boolean hasReply;
        final int page, zoom;
        final List<RectF> regions;

        Mark(long id, String document, int page, int zoom, List<RectF> regions, String quote, String comment) {
            this.id = id;
            this.document = document;
            this.page = page;
            this.zoom = zoom;
            this.regions = regions;
            this.quote = quote;
            this.comment = comment;
        }

        byte[] encode() {
            ByteBuffer buffer = ByteBuffer.allocate(16 * regions.size());
            for (RectF r : regions) buffer.putFloat(r.left).putFloat(r.top).putFloat(r.right).putFloat(r.bottom);
            return buffer.array();
        }
    }

    Set<String> annotatedDocuments() {
        Set<String> ids = new HashSet<>();
        String sql = "SELECT document FROM ink UNION SELECT document FROM marks";
        try (Cursor rows = getReadableDatabase().rawQuery(sql, null)) {
            while (rows.moveToNext()) ids.add(rows.getString(0));
        }
        return ids;
    }

    List<Mark> marks(String document, int page, int zoom) {
        List<Mark> result = new ArrayList<>();
        String query = "SELECT id, document, page, x1, y1, x2, y2, comment, quote, regions, "
            + "EXISTS(SELECT 1 FROM ai_turns WHERE mark=marks.id), zoom FROM marks";
        String[] args = null;
        if (document != null) {
            query += " WHERE document=? AND page=? AND zoom=?";
            args = new String[]{document, Integer.toString(page), Integer.toString(zoom)};
        }
        try (Cursor rows = getReadableDatabase().rawQuery(query + " ORDER BY updated DESC, id DESC", args)) {
            while (rows.moveToNext()) {
                List<RectF> regions = new ArrayList<>();
                if (!rows.isNull(9)) {
                    ByteBuffer data = ByteBuffer.wrap(rows.getBlob(9));
                    while (data.remaining() >= 16) {
                        regions.add(new RectF(data.getFloat(), data.getFloat(), data.getFloat(), data.getFloat()));
                    }
                }
                if (regions.isEmpty()) regions.add(new RectF(rows.getFloat(3), rows.getFloat(4), rows.getFloat(5), rows.getFloat(6)));
                Mark mark = new Mark(rows.getLong(0), rows.getString(1), rows.getInt(2), rows.getInt(11), regions, rows.getString(8), rows.getString(7));
                mark.hasReply = rows.getInt(10) != 0;
                result.add(mark);
            }
        }
        return result;
    }

    byte[] preview(long id) {
        try (Cursor row = getReadableDatabase().rawQuery("SELECT preview FROM marks WHERE id=?",
                new String[]{Long.toString(id)})) {
            return row.moveToFirst() ? row.getBlob(0) : null;
        }
    }

    Mark saveMark(Mark mark, String comment, byte[] preview) {
        ContentValues values = new ContentValues();
        values.put("comment", comment);
        values.put("updated", System.currentTimeMillis());
        long id = mark.id;
        SQLiteDatabase db = getWritableDatabase();
        if (id == 0) {
            values.put("document", mark.document);
            values.put("page", mark.page);
            values.put("zoom", mark.zoom);
            RectF first = mark.regions.get(0);
            values.put("x1", first.left);
            values.put("y1", first.top);
            values.put("x2", first.right);
            values.put("y2", first.bottom);
            values.put("quote", mark.quote);
            if (mark.regions.size() > 1) values.put("regions", mark.encode());
            values.put("preview", preview == null ? new byte[0] : preview);
            id = db.insertOrThrow("marks", null, values);
        } else if (db.update("marks", values, "id=?", new String[]{Long.toString(id)}) == 0) {
            throw new android.database.SQLException("Highlight already deleted");
        }
        Mark result = new Mark(id, mark.document, mark.page, mark.zoom, mark.regions, mark.quote, comment);
        result.hasReply = mark.hasReply;
        return result;
    }

    static final class Turn {
        final String question, answer;

        Turn(String question, String answer) {
            this.question = question;
            this.answer = answer;
        }
    }

    int turnCount(long mark) {
        return (int) android.database.DatabaseUtils.queryNumEntries(getReadableDatabase(), "ai_turns",
            "mark=?", new String[]{Long.toString(mark)});
    }

    // An empty question begins a fresh explanation of the same selection.
    List<Turn> turns(long mark, int limit, int offset) {
        List<Turn> turns = new ArrayList<>();
        String sql = "SELECT question,answer FROM ai_turns WHERE mark=? ORDER BY id DESC LIMIT ? OFFSET ?";
        try (Cursor rows = getReadableDatabase().rawQuery(sql, new String[]{Long.toString(mark),
                Integer.toString(limit), Integer.toString(offset)})) {
            while (rows.moveToNext()) turns.add(new Turn(rows.getString(0), rows.getString(1)));
        }
        return turns;
    }

    Turn lastExplanation(long mark) {
        String sql = "SELECT answer FROM ai_turns WHERE mark=? AND question='' ORDER BY id DESC LIMIT 1";
        try (Cursor rows = getReadableDatabase().rawQuery(sql, new String[]{Long.toString(mark)})) {
            return rows.moveToFirst() ? new Turn("", rows.getString(0)) : null;
        }
    }

    boolean addTurn(long mark, String question, String answer) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            // A late reply must never recreate a deleted mark or its conversation.
            ContentValues values = new ContentValues();
            values.put("updated", System.currentTimeMillis());
            if (db.update("marks", values, "id=?", new String[]{Long.toString(mark)}) == 0) return false;
            values.clear();
            values.put("mark", mark);
            values.put("question", question);
            values.put("answer", answer);
            db.insertOrThrow("ai_turns", null, values);
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    void deleteMark(long id) {
        getWritableDatabase().delete("marks", "id=?", new String[]{Long.toString(id)});
    }

    void deleteDocument(String id, File file) throws IOException {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("marks", "document=?", new String[]{id});
            db.delete("ink", "document=?", new String[]{id});
            if (file != null && file.exists() && (!file.isFile() || !file.delete())) {
                throw new IOException("Cannot delete file");
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    List<Stroke> load(String document, int page, int zoom) {
        List<Stroke> result = new ArrayList<>();
        try (Cursor rows = getReadableDatabase().rawQuery(
                "SELECT id, points, width FROM ink WHERE document=? AND page=? AND zoom=? ORDER BY id",
                new String[]{document, Integer.toString(page), Integer.toString(zoom)})) {
            while (rows.moveToNext()) {
                Stroke stroke = new Stroke(rows.getFloat(2));
                stroke.id = rows.getLong(0);
                ByteBuffer points = ByteBuffer.wrap(rows.getBlob(1));
                while (points.remaining() >= 8) stroke.add(points.getFloat(), points.getFloat());
                result.add(stroke);
            }
        }
        return result;
    }

    void update(String document, int page, int zoom, List<Stroke> insert, List<Stroke> remove) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (Stroke stroke : remove) {
                db.delete("ink", "id=? AND document=? AND page=?",
                    new String[]{Long.toString(stroke.id), document, Integer.toString(page)});
            }
            for (Stroke stroke : insert) {
                ContentValues values = new ContentValues();
                values.put("document", document);
                values.put("page", page);
                values.put("zoom", zoom);
                values.put("width", stroke.width);
                values.put("points", stroke.encode());
                stroke.id = db.insertOrThrow("ink", null, values);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }
}
