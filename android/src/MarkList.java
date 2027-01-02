package fun.puzhen.paperinbox;

import android.content.Intent;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import org.json.JSONObject;
import java.util.*;

/** Group saved excerpts by website, falling back to the sender for local documents. */
final class MarkList extends ListView {
    private final Inbox inbox;
    private final InkStore store;
    private final List<InkStore.Mark> entries = new ArrayList<>();
    private final Map<String, JSONObject> documents = new HashMap<>();
    private final Rows adapter = new Rows();

    MarkList(Inbox inbox, InkStore store) {
        super(inbox);
        this.inbox = inbox;
        this.store = store;
        setAdapter(adapter);
        setOnItemClickListener((list, view, position, id) -> {
            InkStore.Mark mark = entries.get(position);
            inbox.startActivity(new Intent(inbox, Reader.class).putExtra("id", mark.document)
                .putExtra("page", mark.page).putExtra("zoom", mark.zoom).putExtra("mark", mark.id));
        });
    }

    private String source(InkStore.Mark mark) {
        return WebSource.display(inbox, documents.get(mark.document), true);
    }

    int show(Map<String, JSONObject> matching) {
        documents.clear();
        documents.putAll(matching);
        entries.clear();
        Map<String, List<InkStore.Mark>> groups = new LinkedHashMap<>();
        for (InkStore.Mark mark : store.marks(null, 0, 100)) {
            if (documents.containsKey(mark.document)) {
                groups.computeIfAbsent(source(mark), key -> new ArrayList<>()).add(mark);
            }
        }
        for (List<InkStore.Mark> marks : groups.values()) entries.addAll(marks);
        adapter.notifyDataSetChanged();
        return entries.size();
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private final class Row extends LinearLayout {
        final TextView group, title, quote, comment;
        final ImageView excerpt;

        Row() {
            super(inbox);
            setOrientation(VERTICAL);
            group = line(16, true);
            group.setBackgroundColor(0xffeeeeee);
            title = line(15, false);
            quote = line(17, false);
            quote.setMaxLines(8);
            quote.setEllipsize(android.text.TextUtils.TruncateAt.END);
            excerpt = new ImageView(inbox);
            excerpt.setAdjustViewBounds(true);
            excerpt.setMaxHeight(dp(135));
            excerpt.setPadding(dp(12), 0, dp(12), dp(10));
            excerpt.setScaleType(ImageView.ScaleType.FIT_START);
            addView(excerpt, -1, -2);
            comment = line(17, true);
            comment.setMaxLines(5);
            comment.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }

        private TextView line(int size, boolean bold) {
            TextView text = new TextView(inbox);
            text.setTextSize(size);
            text.setTextColor(Color.BLACK);
            text.setPadding(dp(12), dp(10), dp(12), dp(10));
            if (bold) text.setTypeface(Typeface.DEFAULT_BOLD);
            addView(text, -1, -2);
            return text;
        }
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return entries.size(); }
        @Override public InkStore.Mark getItem(int position) { return entries.get(position); }
        @Override public long getItemId(int position) { return getItem(position).id; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            Row row = recycled == null ? new Row() : (Row) recycled;
            InkStore.Mark mark = getItem(position);
            JSONObject item = documents.get(mark.document);
            String group = source(mark);
            boolean first = position == 0 || !source(getItem(position - 1)).equals(group);
            row.group.setVisibility(first ? VISIBLE : GONE);
            row.group.setText(group);
            String title = inbox.getString(R.string.mark_page,
                item.optString("display_name", item.optString("name")), mark.page + 1);
            if (mark.zoom != 100) title += " · " + mark.zoom + "%";
            row.title.setText(mark.hasReply ? inbox.getString(R.string.ai_marked, title) : title);
            row.comment.setText(mark.comment);
            row.comment.setVisibility(mark.comment.isEmpty() ? GONE : VISIBLE);
            // Keep only visible excerpts decoded, regardless of how many marks are saved.
            row.quote.setVisibility(mark.quote.isEmpty() ? GONE : VISIBLE);
            row.quote.setText(mark.quote);
            row.excerpt.setVisibility(mark.quote.isEmpty() ? VISIBLE : GONE);
            if (mark.quote.isEmpty()) {
                byte[] preview = store.preview(mark.id);
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inSampleSize = 2;
                row.excerpt.setImageBitmap(preview == null ? null :
                    BitmapFactory.decodeByteArray(preview, 0, preview.length, options));
            }
            return row;
        }
    }
}
