package fun.puzhen.paperinbox;

import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;

/** Compact, high-contrast controls that float above the paper without resizing it. */
final class WritingTools extends ScrollView {
    private static final float[] WIDTHS = {1.25f, 2.7f, 4.5f, 6.8f};
    private final Reader reader;
    private final InkView page;
    private final LinearLayout tools;
    private final TextView handle, read, area, pen, erase, export, status;
    private final TextView compatibility, fontSize;
    private final View[] widths = new View[WIDTHS.length];

    WritingTools(Reader reader, InkView page) {
        super(reader);
        this.reader = reader;
        this.page = page;
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setClickable(true);
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.WHITE);
        background.setStroke(dp(1), Color.BLACK);
        background.setCornerRadius(dp(12));
        setBackground(background);
        setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout column = new LinearLayout(reader);
        column.setOrientation(LinearLayout.VERTICAL);
        addView(column, new LayoutParams(-1, -2));
        handle = button("", v -> toggle());
        column.addView(handle, -1, dp(42));
        tools = new LinearLayout(reader);
        tools.setOrientation(LinearLayout.VERTICAL);
        column.addView(tools, -1, -2);
        rule();
        read = add(reader.getString(R.string.read), v -> page.select(InkView.Tool.READ));
        area = add(reader.getString(R.string.area), v -> {
            page.select(InkView.Tool.AREA);
            Toast.makeText(reader, R.string.area_hint, Toast.LENGTH_SHORT).show();
        });
        pen = add(reader.getString(R.string.pen), v -> page.select(InkView.Tool.PEN));
        erase = add(reader.getString(R.string.eraser), v -> page.select(InkView.Tool.ERASE));
        rule();
        TextView title = button(reader.getString(R.string.width), null);
        title.setTextSize(13);
        tools.addView(title, -1, dp(30));
        int[] names = {R.string.tip_thin, R.string.tip_normal, R.string.tip_bold, R.string.tip_thick};
        for (int i = 0; i < widths.length; i++) {
            final int index = i;
            View sample = new View(reader) {
                final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(Canvas canvas) {
                    line.setStyle(Paint.Style.STROKE);
                    line.setColor(isSelected() ? Color.WHITE : Color.BLACK);
                    line.setStrokeWidth(WIDTHS[index] * getResources().getDisplayMetrics().density);
                    line.setStrokeCap(Paint.Cap.ROUND);
                    canvas.drawLine(dp(10), getHeight() / 2f, getWidth() - dp(10), getHeight() / 2f, line);
                }
            };
            sample.setContentDescription(reader.getString(names[i]));
            sample.setOnClickListener(v -> {
                chooseWidth(index);
                page.select(InkView.Tool.PEN);
                Delivery.prefs(reader).edit().putInt("penWidth", index).apply();
            });
            widths[i] = sample;
            tools.addView(sample, -1, dp(37));
        }
        rule();
        fontSize = reader.isHtml() ? add("", v -> reader.chooseTextSize()) : null;
        if (fontSize != null) fontSize.setTextSize(13);
        compatibility = reader.isPdf() ? add(reader.getString(R.string.pdf_compat), v -> reader.togglePdf()) : null;
        add(reader.getString(R.string.undo), v -> page.undo());
        export = add(reader.getString(R.string.export_page), v -> reader.exportPage());
        export.setTextSize(13);
        export.setContentDescription(reader.getString(R.string.export_page_hint));
        status = button("", null);
        status.setTextSize(12);
        tools.addView(status, -1, dp(30));
        chooseWidth(Delivery.prefs(reader).getInt("penWidth", 1));
        FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(dp(82), -2, Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        position.setMargins(0, dp(6), dp(6), dp(6));
        setLayoutParams(position);
        setExpanded(!Delivery.prefs(reader).getBoolean("toolsFolded", false));
        addOnLayoutChangeListener((v, left, top, right, bottom, oldL, oldT, oldR, oldB) -> page.setToolBoundary(left));
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) page.syncPanel();
        return super.dispatchTouchEvent(event);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView button(String name, OnClickListener action) {
        TextView button = new TextView(reader);
        button.setTextSize(15);
        button.setTextColor(Color.BLACK);
        button.setGravity(Gravity.CENTER);
        button.setText(name);
        if (action != null) button.setOnClickListener(action);
        return button;
    }

    private TextView add(String name, OnClickListener action) {
        TextView item = button(name, action);
        tools.addView(item, -1, dp(45));
        return item;
    }

    private void rule() {
        View separator = new View(reader);
        separator.setBackgroundColor(0xff999999);
        tools.addView(separator, -1, dp(1));
    }

    private void toggle() {
        boolean expand = tools.getVisibility() == GONE;
        setExpanded(expand);
        Delivery.prefs(reader).edit().putBoolean("toolsFolded", !expand).apply();
    }

    private void setExpanded(boolean expanded) {
        tools.setVisibility(expanded ? VISIBLE : GONE);
        handle.setText(expanded ? reader.getString(R.string.hide_tools) : reader.getString(R.string.tools));
        handle.setContentDescription(expanded ? reader.getString(R.string.collapse_tools) : reader.getString(R.string.expand_tools));
        ViewGroup.LayoutParams size = getLayoutParams();
        size.width = dp(expanded ? 82 : 55);
        setLayoutParams(size);
        scrollTo(0, 0);
    }

    private void mark(View button, boolean selected) {
        if (button.isSelected() == selected && button.getBackground() != null) return;
        button.setSelected(selected);
        button.setBackgroundColor(selected ? Color.BLACK : Color.WHITE);
        if (button instanceof TextView) ((TextView) button).setTextColor(selected ? Color.WHITE : Color.BLACK);
    }

    private void chooseWidth(int index) {
        page.setPenWidth(WIDTHS[index]);
        for (int i = 0; i < widths.length; i++) mark(widths[i], i == index);
    }

    void showTool(InkView.Tool tool) {
        if (fontSize != null) fontSize.setText(reader.getString(R.string.text_size, reader.textZoom()));
        if (compatibility != null) mark(compatibility, reader.compatiblePdf());
        mark(read, tool == InkView.Tool.READ);
        mark(area, tool == InkView.Tool.AREA);
        mark(pen, tool == InkView.Tool.PEN);
        mark(erase, tool == InkView.Tool.ERASE);
        String name = page.isDirect() ? reader.getString(R.string.direct_pen) : reader.getString(R.string.pen);
        if (!name.contentEquals(pen.getText())) pen.setText(name);
    }

    void setStatus(String message) {
        if (!message.contentEquals(status.getText())) status.setText(message);
    }

    void exporting(boolean busy) {
        page.syncPanel();
        export.setEnabled(!busy);
        export.setText(busy ? reader.getString(R.string.exporting) : reader.getString(R.string.export_page));
        export.setContentDescription(reader.getString(busy ? R.string.exporting : R.string.export_page_hint));
    }
}
