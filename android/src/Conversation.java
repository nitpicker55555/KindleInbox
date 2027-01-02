package fun.puzhen.paperinbox;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.InputFilter;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import io.noties.markwon.*;
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin;
import io.noties.markwon.ext.tables.TablePlugin;
import io.noties.markwon.ext.tables.TableRowSpan;
import java.util.ArrayList;
import java.util.List;

/** One question and answer in memory. Page turns continue across the entire conversation. */
final class Conversation extends Dialog {
    private final Reader reader;
    private final InkStore store;
    private final long mark;
    private final Markwon markdown;
    private final Pages pages;
    private final TextView position, status;
    private final Button previous, next, first, latest, ask;
    private final EditText question;
    private int turn, total;

    Conversation(Reader reader, InkStore store, long mark, HighlightEditor editor) {
        super(reader, android.R.style.Theme_Material_Light_NoActionBar);
        this.reader = reader;
        this.store = store;
        this.mark = mark;
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
            | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        markdown = Markwon.builder(reader).usePlugin(TablePlugin.create(reader))
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(new AbstractMarkwonPlugin() {
                @Override public void configureConfiguration(MarkwonConfiguration.Builder builder) {
                    builder.linkResolver((view, url) -> {});
                }
            }).build();
        int pad = Math.round(18 * reader.getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(reader);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        root.setPadding(pad, pad / 2, pad, pad / 2);
        root.setFocusableInTouchMode(true);
        LinearLayout top = row(root);
        button(top, R.string.ai_back, v -> dismiss());
        TextView title = new TextView(reader);
        title.setText(R.string.ai_title);
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        first = button(top, R.string.ai_first, v -> showTurn(0, false));
        latest = button(top, R.string.ai_latest, v -> showTurn(total - 1, false));
        pages = new Pages();
        LinearLayout.LayoutParams body = new LinearLayout.LayoutParams(-1, 0, 1);
        body.setMargins(0, pad, 0, pad);
        root.addView(pages, body);
        LinearLayout navigation = row(root);
        previous = button(navigation, R.string.previous, v -> move(-1));
        position = new TextView(reader);
        position.setTextSize(15);
        position.setGravity(Gravity.CENTER);
        navigation.addView(position, new LinearLayout.LayoutParams(0, -2, 1));
        next = button(navigation, R.string.next, v -> move(1));
        status = new TextView(reader);
        status.setTextColor(Color.BLACK);
        status.setVisibility(View.GONE);
        root.addView(status, -1, -2);
        LinearLayout input = row(root);
        question = new EditText(reader);
        question.setHint(R.string.ai_input);
        question.setTextColor(Color.BLACK);
        question.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4096)});
        question.setMaxLines(3);
        input.addView(question, new LinearLayout.LayoutParams(0, -2, 1));
        ask = button(input, R.string.ai_ask, v -> {
            String text = question.getText().toString().trim();
            if (text.isEmpty()) {
                question.setError(reader.getString(R.string.ai_required));
                question.requestFocus();
                return;
            }
            reader.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(question.getWindowToken(), 0);
            root.requestFocus();
            editor.followUp(text);
        });
        setContentView(root);
        reload();
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout line = new LinearLayout(reader);
        line.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(line, -1, -2);
        return line;
    }

    private Button button(LinearLayout parent, int label, View.OnClickListener listener) {
        Button button = new Button(reader);
        button.setAllCaps(false);
        button.setText(label);
        button.setMinWidth(0);
        button.setOnClickListener(listener);
        parent.addView(button, -2, -2);
        return button;
    }

    void update(boolean busy, String sending, int failure, String progress, boolean full) {
        question.setHint(full ? R.string.ai_input_full : R.string.ai_input);
        if (!sending.isEmpty() && question.length() == 0) question.setText(sending);
        question.setEnabled(!busy);
        ask.setEnabled(!busy);
        ask.setText(failure == 0 ? R.string.ai_ask : R.string.ai_retry);
        status.setVisibility(busy || failure != 0 ? View.VISIBLE : View.GONE);
        if (busy) status.setText(progress == null ? reader.getString(R.string.ai_busy) : progress);
        else if (failure != 0) status.setText(failure);
    }

    void reload() {
        question.setText("");
        total = store.turnCount(mark);
        showTurn(total - 1, false);
    }

    private void showTurn(int index, boolean atEnd) {
        if (index < 0 || index >= total) return;
        List<InkStore.Turn> result = store.turns(mark, 1, total - 1 - index);
        if (result.isEmpty()) return;
        turn = index;
        pages.load(result.get(0), atEnd);
    }

    private void move(int delta) {
        if (!pages.move(delta)) showTurn(turn + delta, delta < 0);
    }

    private void controls(int page, int count) {
        String label = reader.getString(R.string.ai_position, turn + 1, total, page + 1, count);
        if (!label.contentEquals(position.getText())) position.setText(label);
        first.setEnabled(turn > 0 || page > 0);
        latest.setEnabled(turn + 1 < total || page > 0);
        previous.setEnabled(turn > 0 || page > 0);
        next.setEnabled(turn + 1 < total || page + 1 < count);
    }

    @Override public boolean onKeyDown(int code, KeyEvent event) {
        if (code == KeyEvent.KEYCODE_PAGE_DOWN || code == KeyEvent.KEYCODE_PAGE_UP) {
            move(code == KeyEvent.KEYCODE_PAGE_DOWN ? 1 : -1);
            return true;
        }
        return super.onKeyDown(code, event);
    }

    // Keep the original Markdown layout intact across breaks, including list numbering and tables.
    private final class Pages extends TextView {
        private final List<Integer> tops = new ArrayList<>();
        private int page, anchor;
        private boolean last;
        private InkStore.Turn current;
        private int preparedWidth;
        private float downX, downY;

        Pages() {
            super(reader);
            setTextColor(Color.BLACK);
            setTextSize(18);
            setLineSpacing(0, 1.18f);
            setGravity(Gravity.TOP | Gravity.START);
        }

        void load(InkStore.Turn content, boolean atEnd) {
            current = content;
            last = atEnd;
            anchor = page = preparedWidth = 0;
            tops.clear();
            requestLayout();
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            if (current != null && width > 0 && width != preparedWidth) {
                preparedWidth = width;
                SpannableStringBuilder text = new SpannableStringBuilder();
                if (!current.question.isEmpty()) {
                    text.append(reader.getString(R.string.ai_question), new StyleSpan(Typeface.BOLD),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    text.append("\n").append(current.question).append("\n\n");
                }
                try {
                    text.append(markdown.toMarkdown(current.answer));
                    prepareTables(text, width);
                    markdown.setParsedMarkdown(this, text);
                } catch (RuntimeException | StackOverflowError invalid) {
                    setText(current.question.isEmpty() ? current.answer : current.question + "\n\n" + current.answer);
                }
                setMovementMethod(null);
            }
            super.onMeasure(widthSpec, heightSpec);
        }

        // Markwon measures table cells on first draw. Include offscreen rows before counting pages.
        private void prepareTables(Spanned text, int width) {
            TableRowSpan[] rows = text.getSpans(0, text.length(), TableRowSpan.class);
            if (rows.length == 0) return;
            Bitmap strip = Bitmap.createBitmap(width, 1, Bitmap.Config.ARGB_8888);
            try {
                Canvas canvas = new Canvas(strip);
                for (TableRowSpan row : rows) {
                    row.draw(canvas, text, text.getSpanStart(row), text.getSpanEnd(row), 0, 0, 0, 1, getPaint());
                }
            } finally {
                strip.recycle();
            }
        }

        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            Layout layout = getLayout();
            int height = getHeight();
            if (layout == null || height <= 0) return;
            tops.clear();
            tops.add(0);
            int start = 0;
            for (int line = 0; line < layout.getLineCount(); line++) {
                int end = layout.getLineBottom(line);
                if (end - start <= height) continue;
                int lineTop = layout.getLineTop(line);
                if (lineTop > start) {
                    start = lineTop;
                    tops.add(start);
                }
                // One oversized table row can itself span multiple screens.
                while (end - start > height) {
                    start += height;
                    tops.add(start);
                }
            }
            int y = layout.getLineTop(layout.getLineForOffset(Math.min(anchor, length())));
            page = 0;
            while (page + 1 < tops.size() && (last || tops.get(page + 1) <= y)) page++;
            controls(page, tops.size());
        }

        boolean move(int delta) {
            int target = page + delta;
            if (target < 0 || target >= tops.size()) return false;
            page = target;
            last = false;
            Layout layout = getLayout();
            anchor = layout.getLineStart(layout.getLineForVertical(tops.get(page)));
            controls(page, tops.size());
            invalidate();
            return true;
        }

        @Override protected void onDraw(Canvas canvas) {
            if (tops.isEmpty() || getLayout() == null) return;
            int start = tops.get(page);
            int height = page + 1 == tops.size() ? getHeight() : tops.get(page + 1) - start;
            canvas.save();
            canvas.translate(getScrollX(), getScrollY());
            canvas.clipRect(0, 0, getWidth(), height);
            canvas.translate(0, -start);
            getLayout().draw(canvas);
            canvas.restore();
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = event.getX();
                    downY = event.getY();
                    break;
                case MotionEvent.ACTION_UP:
                    float dx = event.getX() - downX;
                    float dy = event.getY() - downY;
                    if (Math.abs(dx) > Math.max(32 * getResources().getDisplayMetrics().density, Math.abs(dy))) {
                        Conversation.this.move(dx < 0 ? 1 : -1);
                    }
                    break;
            }
            return true;
        }
    }
}
