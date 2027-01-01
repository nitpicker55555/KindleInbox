package fun.puzhen.paperinbox;

import android.app.Dialog;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.Locale;

/** A portrait screen preview, independent of the reader's toolbar and ink layer. */
final class WallpaperEditor extends Dialog {
    private enum Position {
        LEFT(R.string.align_left, 0, .5f), TOP(R.string.align_top, .5f, 0), CENTER(R.string.align_center, .5f, .5f),
        BOTTOM(R.string.align_bottom, .5f, 1), RIGHT(R.string.align_right, 1, .5f);

        final int label;
        final float x, y;

        Position(int label, float x, float y) {
            this.label = label;
            this.x = x;
            this.y = y;
        }
    }

    private final Screensaver.Crop crop;
    private final int width, height;
    private final Preview preview;
    private final TextView percent, white, black;
    private final TextView[] positions = new TextView[Position.values().length];
    private Position position;

    WallpaperEditor(Reader reader, File file, Bitmap image) {
        super(reader, android.R.style.Theme_Material_Light_NoActionBar_Fullscreen);
        Point screen = new Point();
        reader.getWindowManager().getDefaultDisplay().getRealSize(screen);
        width = Math.min(screen.x, screen.y);
        height = Math.max(screen.x, screen.y);
        crop = new Screensaver.Crop(file);
        preview = new Preview(image);
        LinearLayout root = new LinearLayout(getContext());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        LinearLayout header = row(root);
        button(header, getContext().getString(R.string.cancel), v -> dismiss());
        TextView title = button(header, getContext().getString(R.string.wallpaper), null);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(19);
        TextView save = button(header, getContext().getString(R.string.set_wallpaper), v -> {
            dismiss();
            Screensaver.set(reader, file, width, height, crop);
        });
        mark(save, true);
        root.addView(preview, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout size = row(root);
        button(size, getContext().getString(R.string.zoom_out), v -> preview.zoomBy(1 / 1.15f, .5f, .5f));
        percent = button(size, "100%", null);
        button(size, getContext().getString(R.string.zoom_in), v -> preview.zoomBy(1.15f, .5f, .5f));
        button(size, getContext().getString(R.string.fit), v -> preview.resize(1));
        button(size, getContext().getString(R.string.fill), v -> preview.resize(preview.fill));
        LinearLayout placement = row(root);
        for (Position choice : Position.values()) {
            TextView item = button(placement, getContext().getString(choice.label), v -> {
                selectPosition(choice);
                preview.update();
            });
            item.setTextSize(15);
            positions[choice.ordinal()] = item;
        }
        selectPosition(Position.CENTER);
        LinearLayout colors = row(root);
        TextView hint = button(colors, getContext().getString(R.string.zoom_hint), null);
        hint.setLayoutParams(new LinearLayout.LayoutParams(0, -1, 1.6f));
        hint.setTextSize(14);
        button(colors, getContext().getString(R.string.rotate), v -> preview.rotate());
        white = button(colors, getContext().getString(R.string.white), v -> background(Color.WHITE));
        black = button(colors, getContext().getString(R.string.black), v -> background(Color.BLACK));
        background(Color.WHITE);
        setContentView(root);
    }

    private int dp(int n) { return Math.round(n * getContext().getResources().getDisplayMetrics().density); }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout row = new LinearLayout(getContext());
        parent.addView(row, -1, dp(54));
        return row;
    }

    private TextView button(LinearLayout row, String name, View.OnClickListener action) {
        TextView view = new TextView(getContext());
        view.setGravity(Gravity.CENTER);
        view.setText(name);
        view.setTextSize(16);
        view.setTextColor(Color.BLACK);
        if (action != null) view.setOnClickListener(action);
        row.addView(view, new LinearLayout.LayoutParams(0, -1, 1));
        return view;
    }

    private void mark(TextView button, boolean active) {
        button.setSelected(active);
        button.setTextColor(active ? Color.WHITE : Color.BLACK);
        button.setBackgroundColor(active ? Color.BLACK : Color.WHITE);
    }

    private void background(int color) {
        crop.color = color;
        mark(white, color == Color.WHITE);
        mark(black, color == Color.BLACK);
        preview.invalidate();
    }

    private void selectPosition(Position choice) {
        if (position == choice) return;
        if (position != null) mark(positions[position.ordinal()], false);
        position = choice;
        if (position != null) mark(positions[position.ordinal()], true);
    }

    private final class Preview extends View {
        final Bitmap image;
        final RectF frame = new RectF();
        final Paint border = new Paint();
        final ScaleGestureDetector pinch;
        float fitWidth, fitHeight, fill;
        private final int slop;
        private float lastX, lastY;
        private boolean moving;

        Preview(Bitmap image) {
            super(WallpaperEditor.this.getContext());
            this.image = image;
            slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
            setContentDescription(getContext().getString(R.string.crop_preview));
            measureImage();
            border.setStyle(Paint.Style.STROKE);
            border.setStrokeWidth(dp(1));
            pinch = new ScaleGestureDetector(getContext(), new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector detector) {
                    zoomBy(detector.getScaleFactor(), (detector.getFocusX() - frame.left) / frame.width(),
                        (detector.getFocusY() - frame.top) / frame.height());
                    return true;
                }
            });
            pinch.setQuickScaleEnabled(false);
            pinch.setStylusScaleEnabled(false);
        }

        private void measureImage() {
            RectF bounds = crop.bounds(image);
            float fit = Math.min(width / bounds.width(), height / bounds.height());
            fitWidth = fit * bounds.width() / width;
            fitHeight = fit * bounds.height() / height;
            fill = 1 / Math.min(fitWidth, fitHeight);
        }

        void rotate() {
            boolean filled = crop.zoom == fill && fill > 1;
            crop.rotation.postRotate(90);
            measureImage();
            if (filled) crop.zoom = fill;
            update();
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            float scale = Math.min((w - dp(24)) / (float) width, (h - dp(24)) / (float) height);
            frame.set(0, 0, width * scale, height * scale);
            frame.offset((w - frame.width()) / 2, (h - frame.height()) / 2);
        }

        @Override protected void onDraw(Canvas canvas) {
            canvas.drawColor(0xffdddddd);
            crop.draw(canvas, image, frame);
            canvas.drawRect(frame, border);
        }

        void resize(float zoom) {
            if (position == null) selectPosition(Position.CENTER);
            crop.zoom = zoom;
            update();
        }

        void zoomBy(float factor, float x, float y) {
            float zoom = Math.max(.1f, Math.min(Math.max(8, fill), factor * crop.zoom));
            if (position == null) {
                crop.x = x + (crop.x - x) * zoom / crop.zoom;
                crop.y = y + (crop.y - y) * zoom / crop.zoom;
            }
            crop.zoom = zoom;
            update();
        }

        private float clamp(float center, float length) {
            float limit = length / 2 - Math.min(.08f, length / 2);
            return Math.max(-limit, Math.min(1 + limit, center));
        }

        private void update() {
            float w = fitWidth * crop.zoom, h = fitHeight * crop.zoom;
            if (position != null) {
                // Align the chosen image edge with the screen even when zoom crops the opposite edge.
                crop.x = .5f + (position.x - .5f) * (1 - w);
                crop.y = .5f + (position.y - .5f) * (1 - h);
            } else {
                crop.x = clamp(crop.x, w);
                crop.y = clamp(crop.y, h);
            }
            String label = String.format(Locale.ROOT, "%d%%", Math.round(crop.zoom * 100));
            if (!label.contentEquals(percent.getText())) percent.setText(label);
            invalidate();
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (frame.isEmpty()) return false;
            pinch.onTouchEvent(event);
            int action = event.getActionMasked();
            if (action != MotionEvent.ACTION_MOVE) moving = false;
            if (action == MotionEvent.ACTION_MOVE && event.getPointerCount() == 1) {
                float dx = event.getX() - lastX, dy = event.getY() - lastY;
                if (!moving && Math.max(Math.abs(dx), Math.abs(dy)) <= slop) return true;
                moving = true;
                selectPosition(null);
                crop.x += dx / frame.width();
                crop.y += dy / frame.height();
                update();
            }
            int index = action == MotionEvent.ACTION_POINTER_UP && event.getActionIndex() == 0 ? 1 : 0;
            lastX = event.getX(index);
            lastY = event.getY(index);
            return true;
        }
    }
}
