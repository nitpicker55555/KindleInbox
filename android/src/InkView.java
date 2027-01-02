package fun.puzhen.paperinbox;

import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import fun.puzhen.paperinbox.InkStore.Stroke;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class InkView extends View {
    enum Tool { READ, AREA, PEN, ERASE }
    private final Reader reader;
    private final DirectInk bridge = new DirectInk();
    private final RectF paper = new RectF();
    private final RectF dirty = new RectF();
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint photo = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final PageMarks marks = new PageMarks();
    private final int slop;
    private final Runnable longPress = this::held;
    private final ArrayList<Stroke> erased = new ArrayList<>();
    private final ArrayList<Stroke> restore = new ArrayList<>();
    private List<Stroke> strokes;
    private Bitmap background;
    private int retiredIndex, retiredZoom;
    private Bitmap retiredPage;
    private boolean pageChanged;
    private Bitmap ink;
    private Canvas inkCanvas;
    private boolean cacheDirty, drawPaths, active, direct;
    private boolean directStroke, panelHasNewInk;
    private int toolBoundary = Integer.MAX_VALUE;
    private float penWidth = 2.7f;
    private boolean sideHeld;
    private int page;
    private int pointer = -1;
    private Stroke stroke;
    private float lastX, lastY;
    private float touchX, touchY;
    private boolean waitingForText;
    private float pendingX, pendingY;
    private boolean erasing, penDetected, navigating, annotating;
    private Tool tool = Tool.READ;

    InkView(Reader reader) {
        super(reader);
        this.reader = reader;
        slop = ViewConfiguration.get(reader).getScaledTouchSlop();
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeJoin(Paint.Join.ROUND);
        pen.setStyle(Paint.Style.STROKE);
    }

    void display(Bitmap bitmap, int index, List<Stroke> saved, List<InkStore.Mark> annotations, long focus) {
        if (reader.isPdf() || reader.isHtml()) {
            pageChanged = true;
            retiredPage = background;
            retiredIndex = page;
            retiredZoom = reader.textZoom();
        }
        waitingForText = false;
        background = bitmap;
        marks.display(annotations, focus);
        page = index;
        strokes = saved;
        panelHasNewInk = false;
        restore.clear();
        layoutPaper();
        drawPaths = false;
        cacheDirty = true;
        invalidate();
    }

    void releaseCaches() {
        retiredPage = null;
        inkCanvas = null;
        ink = null;
        cacheDirty = true;
        if (marks.selection == null) marks.text = null;
    }

    private void layoutPaper() {
        float width = background == null ? 3 : background.getWidth();
        float height = background == null ? 4 : background.getHeight();
        float scale = Math.min(getWidth() / width, getHeight() / height);
        // Keep the ink mask aligned to physical pixels when it replaces direct ink.
        int w = Math.round(width * scale);
        int h = Math.round(height * scale);
        paper.set(0, 0, w, h);
        paper.offset((getWidth() - w) / 2, (getHeight() - h) / 2);
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        layoutPaper();
        cacheDirty = true;
        updateBridge();
    }

    void setActive(boolean value) {
        active = value;
        if (!active && sideHeld) holdEraser(false);
        else updateBridge();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused && sideHeld) holdEraser(false);
        else updateBridge();
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(longPress);
        bridge.disable();
        super.onDetachedFromWindow();
    }

    void setToolBoundary(int left) {
        if (toolBoundary == left) return;
        toolBoundary = left;
        updateBridge();
    }

    void setPenWidth(float width) {
        penWidth = width;
        updateBridge();
    }

    void select(Tool selected) {
        finishStroke();
        tool = selected;
        annotating = false;
        updateBridge();
        reader.toolChanged();
    }

    Tool effectiveTool() { return sideHeld ? Tool.ERASE : tool; }

    boolean writing() { return annotating || effectiveTool() != Tool.READ || waitingForText || marks.selection != null; }

    // A toolbar redraw can replace the transient pen overlay with the last
    // Android frame. Include the whole paper in that frame, even for a tiny
    // button change. A partial onDraw by itself doesn't cover all the ink.
    void syncPanel() {
        if (!panelHasNewInk) return;
        panelHasNewInk = false;
        invalidate();
    }

    void updateBridge() {
        syncPanel();
        boolean enabled = false;
        // Arm before contact, including when fingers are used to turn pages.
        if (active && hasWindowFocus() && isEnabled() && tool != Tool.AREA && effectiveTool() != Tool.ERASE && strokes != null && !paper.isEmpty()) {
            Rect screen = new Rect();
            paper.round(screen);
            screen.right = Math.min(screen.right, toolBoundary);
            int[] location = new int[2];
            getLocationOnScreen(location);
            screen.offset(location[0], location[1]);
            int radius = Math.round(penWidth * paper.width() / (2 * InkStore.WIDTH));
            enabled = bridge.enable(screen, radius);
        } else {
            bridge.disable();
        }
        if (direct != enabled) {
            direct = enabled;
            if (!direct) directStroke = false;
            reader.toolChanged();
        }
    }

    boolean hasInk() { return strokes != null && !strokes.isEmpty(); }

    boolean isDirect() { return direct; }

    // Only completed strokes live in the one-byte-per-pixel mask. Rebuild after
    // erasing or changing pages, then append each new stroke exactly once.
    private void rebuildInk() {
        int w = Math.max(1, Math.round(paper.width()));
        int h = Math.max(1, Math.round(paper.height()));
        if (ink == null || ink.getWidth() != w || ink.getHeight() != h) {
            ink = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8);
            inkCanvas = new Canvas(ink);
            inkCanvas.scale(w / InkStore.WIDTH, w / InkStore.WIDTH);
        } else {
            ink.eraseColor(Color.TRANSPARENT);
        }
        for (Stroke item : strokes) drawStroke(inkCanvas, item);
        cacheDirty = false;
    }

    private void drawStroke(Canvas canvas, Stroke item) {
        pen.setStrokeWidth(item.width);
        canvas.drawPath(item.path, pen);
    }

    private void paintPage(Canvas canvas, RectF bounds) {
        canvas.save();
        canvas.clipRect(bounds);
        canvas.drawColor(Color.WHITE);
        if (background != null) canvas.drawBitmap(background, null, bounds, photo);
        marks.draw(canvas, bounds);
        if (!strokes.isEmpty() && !drawPaths) {
            if (cacheDirty) {
                try {
                    rebuildInk();
                } catch (OutOfMemoryError pressure) {
                    PdfPages.trim();
                    releaseCaches();
                    drawPaths = true;
                }
            }
            if (ink != null) canvas.drawBitmap(ink, null, bounds, photo);
        }
        if (drawPaths || stroke != null) {
            canvas.translate(bounds.left, bounds.top);
            float scale = bounds.width() / InkStore.WIDTH;
            canvas.scale(scale, scale);
            if (drawPaths) for (Stroke item : strokes) drawStroke(canvas, item);
            if (stroke != null) drawStroke(canvas, stroke);
        }
        canvas.restore();
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawColor(0xffeeeeee);
        if (strokes != null) paintPage(canvas, paper);
        if (pageChanged) {
            // The display list must release the previous bitmap before we reuse it for prefetch.
            pageChanged = false;
            Bitmap retired = retiredPage;
            retiredPage = null;
            int index = retiredIndex, zoom = retiredZoom, drawn = page;
            post(() -> {
                if (active) reader.pageDrawn(retired, index, zoom, drawn);
            });
        }
    }

    Bitmap snapshot() {
        int width = Math.max(1, Math.round(paper.width()));
        int height = Math.max(1, Math.round(paper.height()));
        Bitmap image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        paintPage(new Canvas(image), new RectF(0, 0, width, height));
        return image;
    }

    private void erase(float x, float y) {
        for (int i = strokes.size() - 1; i >= 0; --i) {
            if (strokes.get(i).touches(x, y, 14)) {
                erased.add(strokes.remove(i));
                cacheDirty = true;
            }
        }
    }

    private void sample(float x, float y) {
        if (directStroke && x >= toolBoundary) {
            directStroke = false;
            invalidate();
        }
        if (directStroke) {
            x = (float) Math.floor(x) + 0.5f;
            y = (float) Math.floor(y) + 0.5f;
        }
        float scale = InkStore.WIDTH / paper.width();
        x = (x - paper.left) * scale;
        y = (y - paper.top) * scale;
        if (erasing) {
            int steps = Math.max(1, (int) Math.ceil(Math.hypot(x - lastX, y - lastY) / 10));
            for (int i = 1; i <= steps; i++) {
                erase(lastX + (x - lastX) * i / steps, lastY + (y - lastY) * i / steps);
            }
        } else {
            stroke.add(x, y);
            dirty.union(x, y);
        }
        lastX = x;
        lastY = y;
    }

    private void preview() {
        // The display bridge paints the raw pen directly onto the panel. Submitting
        // Android frames here causes the bridge to replay them when the pen lifts.
        if (directStroke) return;
        if (erasing) {
            if (cacheDirty) invalidate();
            return;
        }
        float scale = paper.width() / InkStore.WIDTH;
        float margin = stroke.width * scale + 2;
        invalidate((int) (paper.left + dirty.left * scale - margin),
            (int) (paper.top + dirty.top * scale - margin),
            (int) (paper.left + dirty.right * scale + margin),
            (int) (paper.top + dirty.bottom * scale + margin));
        dirty.set(lastX, lastY, lastX, lastY);
    }

    private static boolean sideButton(MotionEvent event) {
        int mask = MotionEvent.BUTTON_STYLUS_PRIMARY | MotionEvent.BUTTON_STYLUS_SECONDARY
            | MotionEvent.BUTTON_SECONDARY | MotionEvent.BUTTON_TERTIARY;
        return (event.getButtonState() & mask) != 0;
    }

    private void holdEraser(boolean held) {
        if (sideHeld == held) return;
        sideHeld = held;
        boolean wasDirect = direct;
        updateBridge();
        if (direct == wasDirect) reader.toolChanged();
    }

    // A button press while hovering must disarm the panel before the nib lands.
    void hoverButton(MotionEvent event) {
        if (pointer != -1 || event.getToolType(0) != MotionEvent.TOOL_TYPE_STYLUS) return;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE
                || action == MotionEvent.ACTION_HOVER_MOVE || action == MotionEvent.ACTION_HOVER_ENTER) {
            holdEraser(sideButton(event));
        }
    }

    private void begin(int pointerId, int type, float x, float y) {
        directStroke = direct && type == MotionEvent.TOOL_TYPE_STYLUS && x < toolBoundary;
        // Switching the toolbar at pen-down queues a frame for pen-up. The
        // pre-armed pen works independently of the finger navigation tool.
        if (!directStroke && effectiveTool() == Tool.READ) select(Tool.PEN);
        annotating = true;
        pointer = pointerId;
        erasing = effectiveTool() == Tool.ERASE || type == MotionEvent.TOOL_TYPE_ERASER;
        if (!erasing) {
            // Freeze the actual nib footprint at contact. The selected setting
            // can change before this stroke is first drawn by Android.
            float width = penWidth;
            if (directStroke) {
                int pixels = bridge.strokeWidthPixels(getResources().getDisplayMetrics().widthPixels);
                width = pixels * InkStore.WIDTH / paper.width();
            }
            stroke = new Stroke(width);
        }
        lastX = (x - paper.left) * InkStore.WIDTH / paper.width();
        lastY = (y - paper.top) * InkStore.WIDTH / paper.width();
        dirty.set(lastX, lastY, lastX, lastY);
        sample(x, y);
        preview();
    }

    private float pageX(float x) { return (x - paper.left) / paper.width(); }
    private float pageY(float y) { return (y - paper.top) / paper.height(); }

    private void held() {
        if (!active || !hasWindowFocus() || !isEnabled() || !navigating || pointer == -1) return;
        if (reader.isPhoto()) {
            pointer = -1;
            reader.wallpaper(background);
        } else if (marks.text == null) {
            waitingForText = true;
            pendingX = touchX;
            pendingY = touchY;
            reader.requestText();
            android.widget.Toast.makeText(reader, reader.getString(R.string.locating), android.widget.Toast.LENGTH_SHORT).show();
        } else {
            marks.begin(background, pageX(touchX), pageY(touchY));
            invalidate();
        }
    }

    void textReady(PageText text) {
        marks.text = text;
        if (waitingForText) {
            waitingForText = false;
            if (!active || !hasWindowFocus() || !isEnabled()) return;
            marks.begin(background, pageX(touchX), pageY(touchY));
            adjustSelection(pendingX, pendingY, pointer == -1);
        }
    }

    private void adjustSelection(float x, float y, boolean released) {
        marks.drag(pageX(x), pageY(y));
        if (released) {
            pointer = -1;
            PageText.Selection selection = marks.selection;
            marks.selection = null;
            reader.editMark(null, selection, background);
        }
        invalidate();
    }

    void replaceMark(InkStore.Mark previous, InkStore.Mark next) {
        marks.replace(previous, next);
        invalidate();
    }

    private void dismissSelection() {
        waitingForText = false;
        removeCallbacks(longPress);
        if (marks.selection != null) {
            marks.selection = null;
            invalidate();
        }
    }

    private void selectArea(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_CANCEL) {
            pointer = -1;
            dismissSelection();
            return;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            navigating = false;
            if (background == null || !paper.contains(event.getX(), event.getY())) return;
            pointer = event.getPointerId(0);
            touchX = event.getX();
            touchY = event.getY();
            marks.selection = new PageText.Selection(Collections.singletonList(new RectF()), "");
        }
        int index = event.findPointerIndex(pointer);
        if (index < 0 || marks.selection == null) return;
        float x = Math.min(paper.right, Math.max(paper.left, event.getX(index)));
        float y = Math.min(paper.bottom, Math.max(paper.top, event.getY(index)));
        RectF area = marks.selection.lines.get(0);
        area.set(pageX(touchX), pageY(touchY), pageX(x), pageY(y));
        area.sort();
        invalidate();
        if (action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_POINTER_UP) return;
        if (event.getActionIndex() != index) return;
        pointer = -1;
        PageText.Selection selection = marks.selection;
        dismissSelection();
        if (area.width() * paper.width() < slop || area.height() * paper.height() < slop) return;
        select(Tool.READ);
        reader.editMark(null, selection, background);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled() || strokes == null || paper.isEmpty()) return true;
        if (tool == Tool.AREA) {
            selectArea(event);
            return true;
        }
        int action = event.getActionMasked();
        int index = event.getActionIndex();
        if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_DOWN) dismissSelection();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            int type = event.getToolType(index);
            boolean stylus = type == MotionEvent.TOOL_TYPE_STYLUS || type == MotionEvent.TOOL_TYPE_ERASER;
            if (stylus) {
                penDetected = true;
                cancel(); // Discard a palm touch that arrived just before the pen.
                holdEraser(type == MotionEvent.TOOL_TYPE_STYLUS && sideButton(event));
            } else if (pointer != -1 || sideHeld) {
                return true;
            }
            float x = event.getX(index), y = event.getY(index);
            // With a pen, allow deliberate finger swipes even in writing mode.
            // Ignore finger taps there so a resting palm cannot turn the page.
            navigating = !stylus && (effectiveTool() == Tool.READ || penDetected);
            if (!navigating && !paper.contains(x, y)) return true;
            if (navigating) {
                pointer = event.getPointerId(index);
                touchX = x;
                touchY = y;
                if (background != null && paper.contains(x, y) && effectiveTool() == Tool.READ
                        && action == MotionEvent.ACTION_DOWN) {
                    postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                }
                return true;
            }
            requestUnbufferedDispatch(event);
            // Fall back to normal preview if the display process went away.
            if (direct && !bridge.ready()) updateBridge();
            begin(event.getPointerId(index), type, x, y);
            return true;
        }
        if (pointer == -1) return true;
        if (action == MotionEvent.ACTION_CANCEL) { cancel(); holdEraser(false); return true; }
        boolean up = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP;
        if (up && event.getPointerId(index) != pointer) return true;
        index = event.findPointerIndex(pointer);
        if (index < 0) return true;
        if (navigating) {
            float x = event.getX(index), y = event.getY(index);
            float dx = x - touchX, dy = y - touchY;
            boolean moved = Math.max(Math.abs(dx), Math.abs(dy)) > slop;
            if (up || moved) removeCallbacks(longPress);
            if (waitingForText) {
                pendingX = x;
                pendingY = y;
                if (up) pointer = -1;
                return true;
            }
            if (marks.selection != null) {
                adjustSelection(x, y, up);
                return true;
            }
            if (up) {
                pointer = -1;
                if (effectiveTool() == Tool.READ && !moved) {
                    InkStore.Mark mark = marks.at(pageX(x), pageY(y));
                    if (mark != null) reader.editMark(mark, null, background);
                    else reader.tapPage(pageX(x), pageY(y), touchX < getWidth() * 0.4 ? -1 : 1);
                } else if (Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > Math.max(2 * slop, getWidth() / 12)) {
                    reader.turn(dx < 0 ? 1 : -1);
                }
            }
            return true;
        }
        for (int i = 0; i < event.getHistorySize(); i++) {
            sample(event.getHistoricalX(index, i), event.getHistoricalY(index, i));
        }
        boolean stylus = event.getToolType(index) == MotionEvent.TOOL_TYPE_STYLUS;
        if (!up && stylus && sideButton(event) != sideHeld) {
            // Split at the button transition so erasing cannot connect two pen segments.
            finishStroke();
            holdEraser(sideButton(event));
            begin(event.getPointerId(index), event.getToolType(index), event.getX(index), event.getY(index));
            return true;
        }
        sample(event.getX(index), event.getY(index));
        if (up) {
            finishStroke();
            if (stylus) holdEraser(sideButton(event));
        } else preview();
        return true;
    }

    private void cancel() {
        dismissSelection();
        if (pointer == -1) return;
        pointer = -1;
        if (navigating) return;
        if (!erased.isEmpty()) cacheDirty = true;
        strokes.addAll(erased);
        erased.clear();
        stroke = null;
        directStroke = false;
        invalidate();
    }

    void finishStroke() {
        dismissSelection();
        if (pointer == -1) return;
        pointer = -1;
        if (navigating) return;
        if (stroke == null && erased.isEmpty()) return;
        restore.clear();
        if (stroke != null) {
            strokes.add(stroke);
            reader.persist(page, Collections.singletonList(stroke), Collections.emptyList());
            if (!cacheDirty) drawStroke(inkCanvas, stroke);
            stroke = null;
            if (directStroke) {
                // The panel already shows this stroke. Defer the Android frame
                // until a tool change or another deliberate redraw.
                panelHasNewInk = true;
                directStroke = false;
                return;
            }
        } else {
            restore.addAll(erased);
            reader.persist(page, Collections.emptyList(), new ArrayList<>(erased));
            erased.clear();
        }
        invalidate();
    }

    void undo() {
        if (!isEnabled() || pointer != -1 || strokes == null) return;
        if (!restore.isEmpty()) {
            reader.persist(page, new ArrayList<>(restore), Collections.emptyList());
            strokes.addAll(restore);
            restore.clear();
        } else if (!strokes.isEmpty()) {
            Stroke last = strokes.remove(strokes.size() - 1);
            reader.persist(page, Collections.emptyList(), Collections.singletonList(last));
        } else return;
        cacheDirty = true;
        invalidate();
    }
}
