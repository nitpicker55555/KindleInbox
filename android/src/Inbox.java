package fun.puzhen.paperinbox;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.PathShape;
import android.os.Bundle;
import android.text.format.Formatter;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.File;
import java.util.*;
import fun.puzhen.paper.Pairing;

public final class Inbox extends Activity implements SharedPreferences.OnSharedPreferenceChangeListener {
    private SharedPreferences prefs;
    private TextView status, summary, sync;
    private TextView heading, cancel, remove, settings;
    private final Set<String> checked = new LinkedHashSet<>();
    private boolean deleting;
    private static Inbox visible;
    private DownloadProgress download;
    private LinearLayout list;
    private ScrollView scroll;
    private MarkList annotations;
    private InkStore store;
    private Set<String> annotated = Collections.emptySet();
    private enum Tab { FILES, MARKS, FAVORITES }
    private Tab current = Tab.FILES;
    private final TextView[] tabs = new TextView[3];
    private final String[] facets = {"日期", "设备", "类型", "网页来源"};
    private final String[] selected = new String[facets.length];
    private final TextView[] filters = new TextView[facets.length];
    private final List<JSONObject> rows = new ArrayList<>();
    private final Map<String, Boolean> expanded = new HashMap<>();
    private String today;

    static boolean selecting() {
        return visible != null && (visible.deleting || !visible.checked.isEmpty());
    }

    private int dp(int number) {
        return Math.round(getResources().getDisplayMetrics().density * number);
    }

    private LinearLayout line(int direction) {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(direction);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private TextView label(String text, int sp, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(sp);
        view.setTextColor(Color.BLACK);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private void rule(LinearLayout parent, int color) {
        View bar = new View(this);
        bar.setBackgroundColor(color);
        parent.addView(bar, -1, dp(1));
    }

    // VeraDroid fonts can lack the small triangle glyphs entirely.
    private ShapeDrawable arrow(boolean down, int color) {
        Path p = new Path();
        p.moveTo(2, 5);
        p.lineTo(8, 11);
        p.lineTo(14, 5);
        if (!down) {
            Matrix turn = new Matrix();
            turn.setRotate(-90, 8, 8);
            p.transform(turn);
        }
        ShapeDrawable shape = new ShapeDrawable(new PathShape(p, 16, 16));
        shape.getPaint().setColor(color);
        shape.getPaint().setStyle(Paint.Style.STROKE);
        shape.getPaint().setStrokeWidth(2);
        shape.setBounds(0, 0, dp(14), dp(14));
        return shape;
    }

    private ShapeDrawable penIcon() {
        Path pen = new Path();
        pen.moveTo(4, 16);
        pen.lineTo(5, 11);
        pen.lineTo(15, 1);
        pen.lineTo(19, 5);
        pen.lineTo(9, 15);
        pen.close();
        pen.moveTo(12, 4);
        pen.lineTo(16, 8);
        pen.moveTo(2, 21);
        pen.cubicTo(8, 16, 12, 25, 21, 18);
        ShapeDrawable icon = new ShapeDrawable(new PathShape(pen, 24, 24));
        Paint paint = icon.getPaint();
        paint.setColor(Color.BLACK);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(2);
        icon.setBounds(0, 0, dp(20), dp(20));
        return icon;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = Delivery.prefs(this);
        new Catalog(this);
        InboxRemoval.resume(getApplicationContext());
        if (state != null) {
            String tab = state.getString("tab", "FILES");
            current = tab.equals("TAGS") ? Tab.FAVORITES : Tab.valueOf(tab);
            if (state.containsKey("checked")) checked.addAll(state.getStringArrayList("checked"));
            for (int i = 0; i < selected.length; i++) selected[i] = state.getString("filter" + i);
        }
        getWindow().setStatusBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        LinearLayout root = line(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        root.setPadding(dp(22), dp(24), dp(22), dp(14));
        LinearLayout header = line(LinearLayout.HORIZONTAL);
        heading = label("收件箱", 27, true);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        cancel = label("取消", 16, true);
        cancel.setGravity(Gravity.CENTER);
        cancel.setOnClickListener(v -> cancelSelection());
        header.addView(cancel, dp(88), dp(46));
        remove = label("删除", 16, true);
        remove.setGravity(Gravity.CENTER);
        remove.setTextColor(Color.WHITE);
        remove.setBackgroundColor(Color.BLACK);
        remove.setOnClickListener(v -> confirmRemoval());
        header.addView(remove, dp(94), dp(46));
        settings = label("设置", 16, true);
        settings.setGravity(Gravity.CENTER);
        settings.setOnClickListener(v -> startActivityForResult(new Intent(this, Pairing.class), 2));
        header.addView(settings, dp(72), dp(46));
        sync = label("立即同步", 16, true);
        sync.setGravity(Gravity.CENTER);
        sync.setTextColor(Color.WHITE);
        sync.setBackgroundColor(Color.BLACK);
        sync.setOnClickListener(v -> refresh());
        header.addView(sync, dp(94), dp(46));
        root.addView(header, -1, -2);
        status = label("", 15, false);
        status.setPadding(0, dp(12), 0, dp(20));
        root.addView(status);
        download = new DownloadProgress(this, this::updateStatus);
        root.addView(download, -1, dp(14));
        rule(root, Color.BLACK);
        LinearLayout navigation = line(LinearLayout.HORIZONTAL);
        String[] labels = {"文件", "标注", "收藏"};
        for (Tab tab : Tab.values()) {
            TextView button = label(labels[tab.ordinal()], 17, true);
            tabs[tab.ordinal()] = button;
            button.setGravity(Gravity.CENTER);
            button.setOnClickListener(v -> {
                if (current == tab) return;
                current = tab;
                Arrays.fill(selected, null);
                expanded.clear();
                scroll.scrollTo(0, 0);
                showRows();
            });
            navigation.addView(button, new LinearLayout.LayoutParams(0, -1, 1));
        }
        root.addView(navigation, -1, dp(48));
        rule(root, Color.BLACK);
        LinearLayout filterBar = line(LinearLayout.HORIZONTAL);
        for (int i = 0; i < filters.length; i++) {
            int index = i;
            TextView filter = filters[i] = label("", 15, true);
            filter.setSingleLine();
            filter.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            filter.setGravity(Gravity.CENTER);
            filter.setCompoundDrawablePadding(dp(5));
            LinearLayout cell = line(LinearLayout.HORIZONTAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(dp(3), 0, dp(3), 0);
            cell.addView(filter, -2, -1);
            cell.setOnClickListener(v -> selectFilter(index));
            filterBar.addView(cell, new LinearLayout.LayoutParams(0, -1, i == 1 || i == 3 ? 1.45f : 1));
        }
        summary = label("", 14, false);
        summary.setGravity(Gravity.CENTER);
        summary.setOnClickListener(v -> {
            Arrays.fill(selected, null);
            showRows();
        });
        filterBar.addView(summary, dp(84), -1);
        root.addView(filterBar, -1, dp(52));
        rule(root, Color.BLACK);
        scroll = new ScrollView(this);
        list = line(LinearLayout.VERTICAL);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        store = new InkStore(this);
        annotations = new MarkList(this, store);
        root.addView(annotations, new LinearLayout.LayoutParams(-1, 0, 1));
        rule(root, Color.BLACK);
        Switch auto = new Switch(this);
        auto.setText("自动打开新收到的文档");
        auto.setTextColor(Color.BLACK);
        auto.setTextSize(16);
        auto.setChecked(prefs.getBoolean("auto", true));
        auto.setOnCheckedChangeListener((v, enabled) -> {
            SharedPreferences.Editor editor = prefs.edit().putBoolean("auto", enabled);
            if (!enabled) editor.remove("pending");
            editor.apply();
        });
        root.addView(auto, -1, dp(62));
        setContentView(root);
        if (state == null) refresh();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("tab", current.name());
        if (!deleting) state.putStringArrayList("checked", new ArrayList<>(checked));
        for (int i = 0; i < selected.length; i++) state.putString("filter" + i, selected[i]);
    }

    @Override protected void onDestroy() {
        InkStore.worker.execute(store::close);
        super.onDestroy();
    }

    private void refresh() {
        if (Delivery.needsStorage(this)) {
            requestPermissions(new String[]{Delivery.STORAGE}, 1);
            return;
        }
        if (!Pairing.configured(this)) return;
        SyncJob.schedule(this, false);
        SyncJob.manual(this);
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == 2 && result == RESULT_OK) {
            stopService(new Intent(this, LiveInbox.class));
            prefs.edit().remove("paired").remove("last").remove("status").apply();
            refresh();
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] grants) {
        if (!Delivery.needsStorage(this)) refresh();
        else status.setText("允许存储权限后，点立即同步");
    }

    @Override protected void onResume() {
        super.onResume();
        visible = this;
        prefs.registerOnSharedPreferenceChangeListener(this);
        download.resume();
        updateStatus();
        fillList();
        // Queue behind any last stroke saved as the reader closed.
        InkStore.worker.execute(() -> {
            Set<String> documents;
            try { documents = store.annotatedDocuments(); }
            catch (android.database.SQLException unavailable) { return; }
            runOnUiThread(() -> {
                if (visible != this || annotated.equals(documents)) return;
                annotated = documents;
                if (current != Tab.MARKS) showRows();
            });
        });
        SyncJob.openPending(this);
    }

    @Override protected void onPause() {
        if (visible == this) visible = null;
        download.pause();
        prefs.unregisterOnSharedPreferenceChangeListener(this);
        super.onPause();
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences settings, String key) {
        if (key.startsWith("item_") && !deleting) fillList();
        if (key.equals("status") || key.equals("last")) updateStatus();
    }

    private void updateStatus() {
        if (!Pairing.configured(this)) {
            status.setText("请先在设置中导入 kindle-inbox.json");
            sync.setEnabled(false);
            return;
        }
        String receiving = download.label(true);
        if (receiving != null) {
            status.setText(receiving);
            sync.setEnabled(false);
            return;
        }
        if (!Pairing.relay(this)) {
            status.setText("仅局域网直传 · 请保持亮屏并连接同一网络");
            sync.setEnabled(true);
            return;
        }
        String message = prefs.getString("status", "");
        long last = prefs.getLong("last", 0);
        if (message.isEmpty()) {
            String label = LiveInbox.active ? "即时收件  ·  最近同步  " : "最近同步  ";
            message = last == 0 ? "等待连接中转服务器" : label + date(last);
        }
        status.setText(message);
        sync.setEnabled(!message.equals("正在同步…"));
    }

    private String date(long millis) {
        return new java.text.SimpleDateFormat("MM月dd日  HH:mm", Locale.CHINA).format(new Date(millis));
    }

    private void fillList() {
        rows.clear();
        java.text.DateFormat day = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);
        String now = day.format(new Date());
        if (!now.equals(today)) expanded.clear();
        today = now;
        for (Map.Entry<String, ?> pair : prefs.getAll().entrySet()) {
            if (!pair.getKey().startsWith("item_")) continue;
            try {
                JSONObject item = new JSONObject(pair.getValue().toString());
                item.put("day", day.format(new Date(item.optLong("saved"))));
                if (item.optBoolean("note") || Delivery.file(this, item).isFile()) rows.add(item);
            } catch (JSONException ignored) { }
        }
        Collections.sort(rows, (a, b) -> Long.compare(b.optLong("saved"), a.optLong("saved")));
        if (!checked.isEmpty() && !deleting) {
            Set<String> present = new HashSet<>();
            for (JSONObject item : rows) present.add(item.optString("id"));
            checked.retainAll(present);
        }
        showRows();
        if (!rows.isEmpty() && !rows.get(0).optBoolean("note")) {
            String latest = rows.get(0).optString("id");
            PdfPages.prepare(this, Files.resolve(this, latest), prefs.getInt("page_" + latest, 0));
        }
    }

    private String value(JSONObject item, int index) {
        boolean note = item.optBoolean("note");
        if (index == 0) return item.optString("day");
        if (index == 1) return note ? "Kindle 本机" : item.optString("source");
        if (index == 3) return item.optString("site");
        if (note) return "笔记";
        String name = item.optString("name");
        File file = new File(name);
        if (Reader.isPicture(file)) return "图片";
        if (HtmlPages.supports(file)) return "网页";
        int dot = name.lastIndexOf('.');
        return dot > 0 && name.length() - dot <= 8 ? name.substring(dot + 1).toUpperCase(Locale.ROOT) : "其他";
    }

    private void selectFilter(int index) {
        Set<String> options = new LinkedHashSet<>();
        for (JSONObject item : rows) options.add(value(item, index));
        options.remove("");
        List<String> labels = new ArrayList<>(options);
        labels.add(0, "全部" + facets[index]);
        new android.app.AlertDialog.Builder(this).setTitle("按" + facets[index] + "筛选")
            .setSingleChoiceItems(labels.toArray(new String[0]), Math.max(0, labels.indexOf(selected[index])),
                (dialog, position) -> {
                    selected[index] = position == 0 ? null : labels.get(position);
                    if (index == 0) expanded.clear();
                    dialog.dismiss();
                    showRows();
                }).setNegativeButton("取消", null).show();
    }

    private void select(TextView view, boolean selected) {
        view.setSelected(selected);
        view.setBackgroundColor(selected ? Color.BLACK : Color.WHITE);
        view.setTextColor(selected ? Color.WHITE : Color.BLACK);
    }

    private void selectionHeader() {
        boolean selecting = !checked.isEmpty();
        heading.setText(selecting ? "已选 " + checked.size() + " 项" : "收件箱");
        sync.setVisibility(selecting ? View.GONE : View.VISIBLE);
        settings.setVisibility(selecting ? View.GONE : View.VISIBLE);
        cancel.setVisibility(selecting ? View.VISIBLE : View.GONE);
        remove.setVisibility(selecting ? View.VISIBLE : View.GONE);
        remove.setText(deleting ? "删除中…" : "删除");
        remove.setEnabled(!deleting);
        cancel.setEnabled(!deleting);
        for (TextView tab : tabs) tab.setEnabled(!selecting);
        for (TextView filter : filters) ((View) filter.getParent()).setEnabled(!selecting);
    }

    private void toggle(String id) {
        if (deleting) return;
        if (!checked.add(id)) checked.remove(id);
        showRows();
        if (checked.isEmpty()) SyncJob.openPending(this);
    }

    private void cancelSelection() {
        if (deleting) return;
        checked.clear();
        showRows();
        SyncJob.openPending(this);
    }

    @Override public void onBackPressed() {
        if (checked.isEmpty()) super.onBackPressed();
        else cancelSelection();
    }

    private void confirmRemoval() {
        if (checked.isEmpty() || deleting) return;
        Set<String> ids = new LinkedHashSet<>(checked);
        new android.app.AlertDialog.Builder(this)
            .setTitle("删除选中的 " + ids.size() + " 项？")
            .setMessage("将从这台 Kindle 删除所选文件及其手写笔迹、标注和注释。删除后无法恢复。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除", (dialog, which) -> {
                deleting = true;
                selectionHeader();
                Context app = getApplicationContext();
                InkStore.worker.execute(() -> {
                    int failed = InboxRemoval.remove(app, ids);
                    runOnUiThread(() -> {
                        String message = failed == 0 ? "已删除 " + ids.size() + " 项" : failed + " 项删除失败，请重试";
                        Toast.makeText(app, message, Toast.LENGTH_SHORT).show();
                        if (isDestroyed() || isFinishing()) return;
                        deleting = false;
                        checked.clear();
                        fillList();
                        if (visible == this) SyncJob.openPending(this);
                    });
                });
            }).show();
    }

    private boolean isFavorite(String id) {
        String key = "favorite_" + id;
        if (prefs.contains(key)) return prefs.getBoolean(key, false);
        // Existing 1.9 tags count as a favorite until the first explicit toggle.
        return !prefs.getStringSet("tags_" + id, Collections.emptySet()).isEmpty();
    }

    private void favoriteState(TextView button, boolean active) {
        button.setSelected(active);
        button.setText(active ? "已收藏" : "收藏");
        button.setContentDescription(active ? "取消收藏" : "收藏");
        Path path = new Path();
        for (int i = 0; i < 10; i++) {
            double angle = i * Math.PI / 5 - Math.PI / 2;
            float radius = i % 2 == 0 ? 10 : 4.8f;
            float x = 12 + radius * (float) Math.cos(angle);
            float y = 12 + radius * (float) Math.sin(angle);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        path.close();
        ShapeDrawable star = new ShapeDrawable(new PathShape(path, 24, 24));
        Paint paint = star.getPaint();
        paint.setStyle(active ? Paint.Style.FILL_AND_STROKE : Paint.Style.STROKE);
        paint.setStrokeWidth(1.8f);
        paint.setStrokeJoin(Paint.Join.ROUND);
        star.setBounds(0, 0, dp(21), dp(21));
        button.setCompoundDrawables(null, star, null, null);
    }

    private void showRows() {
        selectionHeader();
        list.removeAllViews();
        for (int i = 0; i < tabs.length; i++) select(tabs[i], current.ordinal() == i);
        boolean favorites = current == Tab.FAVORITES;
        boolean filtered = false;
        for (int i = 0; i < filters.length; i++) {
            filtered |= selected[i] != null;
            TextView filter = filters[i];
            filter.setText(selected[i] == null ? facets[i] : selected[i]);
            boolean active = selected[i] != null;
            filter.setTextColor(active ? Color.WHITE : Color.BLACK);
            ((View) filter.getParent()).setBackgroundColor(active ? Color.BLACK : Color.WHITE);
            filter.setCompoundDrawables(null, null, arrow(true, filter.getCurrentTextColor()), null);
        }
        Map<String, List<JSONObject>> groups = new LinkedHashMap<>();
        Map<String, JSONObject> matching = new LinkedHashMap<>();
        for (JSONObject item : rows) {
            String id = item.optString("id");
            if (favorites && !isFavorite(id)) continue;
            boolean include = true;
            for (int i = 0; i < filters.length; i++) {
                if (selected[i] != null && !selected[i].equals(value(item, i))) include = false;
            }
            if (!include) continue;
            groups.computeIfAbsent(value(item, 0), key -> new ArrayList<>()).add(item);
            matching.put(id, item);
        }
        boolean reviewing = current == Tab.MARKS;
        int matches = reviewing ? annotations.show(matching) : matching.size();
        annotations.setVisibility(reviewing && matches > 0 ? View.VISIBLE : View.GONE);
        scroll.setVisibility(reviewing && matches > 0 ? View.GONE : View.VISIBLE);
        summary.setText(filtered ? "清除筛选" : matches + " 项");
        summary.setEnabled(filtered && checked.isEmpty());
        if (matches == 0) {
            String hint = "从电脑或平板发送的文件会显示在这里";
            if (reviewing) hint = "打开 PDF 或网页，长按一行文字，拖动可调整标注范围";
            if (favorites) hint = "点文件右侧的星标即可收藏";
            TextView empty = label(filtered ? "没有符合条件的记录" : hint, 17, false);
            empty.setGravity(Gravity.CENTER);
            list.addView(empty, -1, dp(160));
        }
        if (reviewing) return;
        for (Map.Entry<String, List<JSONObject>> group : groups.entrySet()) {
            String day = group.getKey();
            boolean open = expanded.getOrDefault(day, favorites || day.equals(today) || selected[0] != null);
            String title = (day.equals(today) ? "今天  ·  " : "") + day + "    " + group.getValue().size() + " 项";
            TextView header = label(title, 15, true);
            header.setCompoundDrawablePadding(dp(10));
            header.setCompoundDrawables(arrow(open, Color.BLACK), null, null, null);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setBackgroundColor(0xffeeeeee);
            header.setPadding(dp(12), 0, dp(12), 0);
            header.setOnClickListener(v -> {
                expanded.put(day, !open);
                showRows();
            });
            list.addView(header, -1, dp(44));
            if (open) for (JSONObject item : group.getValue()) addRow(item);
        }
    }

    private void addRow(JSONObject item) {
        String id = item.optString("id");
        String name = item.optString("display_name", item.optString("name"));
        String ext = name.substring(name.lastIndexOf('.') + 1).toUpperCase(Locale.US);
        LinearLayout row = line(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(15), 0, dp(15));
        boolean note = item.optBoolean("note");
        String kind = ext.length() <= 4 && name.contains(".") ? ext : "文件";
        TextView type = label(note ? "笔记" : kind, 13, true);
        GradientDrawable border = new GradientDrawable();
        border.setStroke(dp(1), Color.BLACK);
        type.setBackground(border);
        type.setGravity(Gravity.CENTER);
        row.addView(type, dp(48), dp(58));
        LinearLayout info = line(LinearLayout.VERTICAL);
        info.setPadding(dp(15), 0, dp(8), 0);
        TextView title = label(name, 18, true);
        if (annotated.contains(id)) {
            title.setCompoundDrawables(penIcon(), null, null, null);
            title.setCompoundDrawablePadding(dp(6));
            title.setContentDescription(name + "，有笔迹或标注");
        }
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(title);
        String time = new java.text.SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(item.optLong("saved")));
        String size = note ? prefs.getInt("pages_" + id, 1) + " 页" :
            Formatter.formatShortFileSize(this, item.optLong("size"));
        String site = value(item, 3);
        String description = (site.isEmpty() ? "" : site + "    ·    ")
            + value(item, 1) + "    ·    " + time + "    ·    " + size;
        TextView detail = label(description, 14, false);
        detail.setPadding(0, dp(5), 0, 0);
        info.addView(detail);
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        row.setOnLongClickListener(v -> {
            toggle(id);
            return true;
        });
        list.addView(row, -1, -2);
        rule(list, 0xffbbbbbb);
        if (!checked.isEmpty()) {
            CheckBox box = new CheckBox(this);
            box.setButtonTintList(android.content.res.ColorStateList.valueOf(Color.BLACK));
            box.setChecked(checked.contains(id));
            box.setClickable(false);
            box.setFocusable(false);
            row.addView(box, dp(60), dp(52));
            row.setBackgroundColor(box.isChecked() ? 0xffdedede : Color.WHITE);
            row.setOnClickListener(v -> toggle(id));
            return;
        }
        TextView favorite = label("", 13, true);
        favorite.setGravity(Gravity.CENTER);
        favoriteState(favorite, isFavorite(id));
        favorite.setOnLongClickListener(v -> row.performLongClick());
        favorite.setOnClickListener(v -> {
            boolean active = !isFavorite(id);
            prefs.edit().putBoolean("favorite_" + id, active).apply();
            if (current == Tab.FAVORITES) showRows();
            else favoriteState(favorite, active);
        });
        row.addView(favorite, dp(64), dp(52));
        TextView open = label("", 15, false);
        open.setCompoundDrawables(arrow(false, Color.BLACK), null, null, null);
        row.addView(open, dp(16), dp(24));
        row.setOnClickListener(v -> {
            if (note || Reader.supports(new File(name))) {
                startActivity(new Intent(this, Reader.class).putExtra("id", id));
            } else Files.open(this, id);
        });
    }
}
