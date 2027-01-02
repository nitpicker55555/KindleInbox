package fun.puzhen.paperinbox;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.PathShape;
import android.os.Bundle;
import android.text.format.Formatter;
import android.text.format.DateUtils;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.File;
import java.util.*;
import fun.puzhen.paper.Pairing;

public final class Inbox extends Activity implements SharedPreferences.OnSharedPreferenceChangeListener {
    private SharedPreferences prefs;
    private TextView status, summary, sync, importFile;
    private TextView heading, cancel, remove, settings;
    private final Set<String> checked = new LinkedHashSet<>();
    private boolean deleting;
    private static Inbox visible;
    private DownloadProgress download;
    private LinearLayout list, recent, cards;
    private HorizontalScrollView shelf;
    private ScrollView scroll;
    private MarkList annotations;
    private InkStore store;
    private Set<String> annotated = Collections.emptySet();
    private enum Tab { FILES, MARKS, FAVORITES }
    private Tab current = Tab.FILES;
    private final TextView[] tabs = new TextView[3];
    private final int[] facets = {R.string.by_date, R.string.by_device, R.string.by_type, R.string.by_site};
    private final int[] allOptions = {R.string.all_dates, R.string.all_devices, R.string.all_types, R.string.all_sites};
    private String[] restoredFilters;
    private final String[] selected = new String[facets.length];
    private final TextView[] filters = new TextView[facets.length];
    private final List<JSONObject> rows = new ArrayList<>();
    private final Map<String, Boolean> expanded = new HashMap<>();
    private String today;

    static void openImported() {
        if (visible != null) SyncJob.openPending(visible);
    }

    static void refreshReplies() {
        if (visible != null && visible.current == Tab.MARKS) visible.showRows();
    }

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
            restoredFilters = state.getStringArray("filterDocuments");
        }
        getWindow().setStatusBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        LinearLayout root = line(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        root.setPadding(dp(22), dp(24), dp(22), dp(14));
        LinearLayout header = line(LinearLayout.HORIZONTAL);
        heading = label(getString(R.string.inbox), 27, true);
        heading.setMaxLines(1);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        cancel = label(getString(R.string.cancel), 16, true);
        cancel.setGravity(Gravity.CENTER);
        cancel.setOnClickListener(v -> cancelSelection());
        header.addView(cancel, dp(88), dp(46));
        remove = label(getString(R.string.delete), 16, true);
        remove.setGravity(Gravity.CENTER);
        remove.setTextColor(Color.WHITE);
        remove.setBackgroundColor(Color.BLACK);
        remove.setOnClickListener(v -> confirmRemoval());
        header.addView(remove, dp(94), dp(46));
        settings = label(getString(R.string.settings), 16, true);
        settings.setGravity(Gravity.CENTER);
        settings.setOnClickListener(v -> startActivityForResult(new Intent(this, Pairing.class), 2));
        header.addView(settings, dp(72), dp(46));
        sync = label(getString(R.string.sync), 16, true);
        sync.setGravity(Gravity.CENTER);
        sync.setTextColor(Color.WHITE);
        sync.setBackgroundColor(Color.BLACK);
        sync.setOnClickListener(v -> refresh());
        header.addView(sync, dp(94), dp(46));
        root.addView(header, -1, -2);
        status = label("", 15, false);
        status.setPadding(0, dp(12), 0, dp(20));
        LinearLayout actions = line(LinearLayout.HORIZONTAL);
        actions.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        importFile = label(getString(R.string.import_file), 15, true);
        importFile.setGravity(Gravity.CENTER);
        importFile.setOnClickListener(v -> BooksImport.choose(this));
        actions.addView(importFile, dp(92), dp(46));
        root.addView(actions, -1, -2);
        download = new DownloadProgress(this, this::updateStatus);
        root.addView(download, -1, dp(14));
        rule(root, Color.BLACK);
        recent = line(LinearLayout.VERTICAL);
        TextView recentTitle = label(getString(R.string.recent_reads), 17, true);
        recentTitle.setPadding(0, dp(9), 0, dp(7));
        recent.addView(recentTitle);
        shelf = new HorizontalScrollView(this);
        shelf.setHorizontalScrollBarEnabled(false);
        cards = line(LinearLayout.HORIZONTAL);
        shelf.addView(cards);
        shelf.setPadding(0, 0, 0, dp(12));
        recent.addView(shelf, -1, -2);
        rule(recent, Color.BLACK);
        root.addView(recent, -1, -2);
        LinearLayout navigation = line(LinearLayout.HORIZONTAL);
        String[] labels = {getString(R.string.files), getString(R.string.highlights), getString(R.string.favorites)};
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
        auto.setText(getString(R.string.auto_open));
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
        // A language change recreates the activity with different filter labels.
        String[] documents = new String[selected.length];
        for (int i = 0; i < selected.length; i++) {
            if (selected[i] == null) continue;
            for (JSONObject item : rows) {
                if (selected[i].equals(value(item, i))) {
                    documents[i] = item.optString("id");
                    break;
                }
            }
        }
        state.putStringArray("filterDocuments", documents);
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
        if (code == BooksImport.CHOOSE && result == RESULT_OK && data != null) {
            BooksImport.selected(this, data.getData());
        }
        if (code == 2 && result == RESULT_OK) {
            stopService(new Intent(this, LiveInbox.class));
            prefs.edit().remove("paired").remove("last").remove("status").apply();
            refresh();
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] grants) {
        if (!Delivery.needsStorage(this)) refresh();
        else status.setText(getString(R.string.storage_sync));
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
        String receiving = download.label(true);
        if (receiving != null) {
            status.setText(receiving);
            sync.setEnabled(false);
            return;
        }
        if (!Pairing.configured(this)) {
            status.setText(getString(R.string.pair_needed));
            sync.setEnabled(false);
            return;
        }
        if (!Pairing.relay(this)) {
            status.setText(getString(R.string.lan_only));
            sync.setEnabled(true);
            return;
        }
        String state = prefs.getString("status", "");
        sync.setEnabled(!state.equals("sync_running"));
        if (!state.isEmpty()) {
            // Builds before localization stored raw text here. Never use it as a UI label.
            int id = state.startsWith("sync_")
                ? getResources().getIdentifier(state, "string", getPackageName()) : 0;
            status.setText(id == 0 ? getString(R.string.sync_retry) : getString(id, prefs.getString("status_detail", "")));
            return;
        }
        long last = prefs.getLong("last", 0);
        status.setText(last == 0 ? getString(R.string.connecting)
            : getString(LiveInbox.active ? R.string.live_sync : R.string.last_sync, date(last)));
    }

    private String date(long millis) {
        return DateUtils.formatDateTime(this, millis,
            DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME
            | DateUtils.FORMAT_ABBREV_MONTH);
    }

    private void fillList() {
        rows.clear();
        java.text.DateFormat day = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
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
        showRecent();
        if (restoredFilters != null) {
            for (JSONObject item : rows) {
                for (int i = 0; i < selected.length; i++) {
                    if (item.optString("id").equals(restoredFilters[i])) selected[i] = value(item, i);
                }
            }
            restoredFilters = null;
        }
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
        if (index == 1) return WebSource.sender(this, item);
        if (index == 3) return WebSource.display(this, item, false);
        if (note) return getString(R.string.note);
        String name = item.optString("name");
        File file = new File(name);
        if (Reader.isPicture(file)) return getString(R.string.image);
        if (HtmlPages.supports(file)) return getString(R.string.webpage);
        int dot = name.lastIndexOf('.');
        return dot > 0 && name.length() - dot <= 8 ? name.substring(dot + 1).toUpperCase(Locale.ROOT) : getString(R.string.other);
    }

    private void showRecent() {
        List<JSONObject> read = new ArrayList<>();
        for (JSONObject item : rows) {
            if (prefs.contains("page_" + item.optString("id"))) read.add(item);
        }
        // Older builds saved only the page. Preserve their inbox order after dated reads.
        read.sort(Comparator.comparingLong((JSONObject item) ->
            prefs.getLong("read_at_" + item.optString("id"), 0)).reversed());
        cards.removeAllViews();
        shelf.scrollTo(0, 0);
        int available = dp(getResources().getConfiguration().screenWidthDp - 44);
        int width = Math.min(dp(320), Math.max(dp(236), (available - dp(20)) / 3));
        for (int i = 0; i < Math.min(8, read.size()); i++) {
            JSONObject item = read.get(i);
            String id = item.optString("id");
            int page = prefs.getInt("page_" + id, 0) + 1;
            int count = prefs.getInt("pages_" + id, 0);
            long last = prefs.getLong("read_at_" + id, 0);
            LinearLayout card = line(LinearLayout.VERTICAL);
            GradientDrawable border = new GradientDrawable();
            border.setStroke(dp(1), Color.DKGRAY);
            border.setCornerRadius(dp(8));
            card.setBackground(border);
            card.setPadding(dp(12), dp(9), dp(12), dp(9));
            TextView title = label(item.optString("display_name", item.optString("name")), 16, true);
            title.setSingleLine();
            title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            card.addView(title, -1, -2);
            String position = count > 0 ? getString(R.string.read_position, page, count)
                : getString(R.string.read_page, page);
            String duration = last > 0 ? readingTime(prefs.getLong("read_ms_" + id, 0)) : "";
            TextView detail = label(position + duration, 14, false);
            detail.setPadding(0, dp(4), 0, dp(2));
            card.addView(detail);
            card.addView(label(last > 0 ? getString(R.string.read_last, date(last))
                : getString(R.string.read_legacy), 13, false));
            if (count > 0) {
                ProgressBar positionBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                positionBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Color.BLACK));
                positionBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xffcccccc));
                positionBar.setMax(count);
                positionBar.setProgress(page);
                positionBar.setPadding(0, dp(6), 0, 0);
                card.addView(positionBar, -1, dp(10));
            }
            card.setOnClickListener(v -> startActivity(new Intent(this, Reader.class).putExtra("id", id)));
            card.setOnLongClickListener(v -> {
                toggle(id);
                return true;
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, -2);
            if (i > 0) params.leftMargin = dp(10);
            cards.addView(card, params);
        }
    }

    private String readingTime(long millis) {
        long seconds = millis / 1000;
        if (seconds < 60) return getString(R.string.read_seconds, seconds);
        if (seconds < 3600) return getString(R.string.read_minutes, seconds / 60, seconds % 60);
        return getString(R.string.read_hours, seconds / 3600, seconds / 60 % 60);
    }

    private void selectFilter(int index) {
        Set<String> options = new LinkedHashSet<>();
        for (JSONObject item : rows) options.add(value(item, index));
        options.remove("");
        List<String> labels = new ArrayList<>(options);
        labels.add(0, getString(allOptions[index]));
        new android.app.AlertDialog.Builder(this).setTitle(getString(R.string.filter_title, getString(facets[index])))
            .setSingleChoiceItems(labels.toArray(new String[0]), Math.max(0, labels.indexOf(selected[index])),
                (dialog, position) -> {
                    selected[index] = position == 0 ? null : labels.get(position);
                    if (index == 0) expanded.clear();
                    dialog.dismiss();
                    showRows();
                }).setNegativeButton(getString(R.string.cancel), null).show();
    }

    private void select(TextView view, boolean selected) {
        view.setSelected(selected);
        view.setBackgroundColor(selected ? Color.BLACK : Color.WHITE);
        view.setTextColor(selected ? Color.WHITE : Color.BLACK);
    }

    private void selectionHeader() {
        boolean selecting = !checked.isEmpty();
        heading.setTextSize(selecting ? 18 : 27);
        heading.setText(selecting ? getString(R.string.selection, checked.size()) : getString(R.string.inbox));
        importFile.setEnabled(!selecting);
        recent.setVisibility(selecting || cards.getChildCount() == 0 ? View.GONE : View.VISIBLE);
        sync.setVisibility(selecting ? View.GONE : View.VISIBLE);
        settings.setVisibility(selecting ? View.GONE : View.VISIBLE);
        cancel.setVisibility(selecting ? View.VISIBLE : View.GONE);
        remove.setVisibility(selecting ? View.VISIBLE : View.GONE);
        remove.setText(deleting ? getString(R.string.deleting) : getString(R.string.delete));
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
            .setTitle(getResources().getQuantityString(R.plurals.delete_selection, ids.size(), ids.size()))
            .setMessage(getString(R.string.delete_warning))
            .setNegativeButton(getString(R.string.cancel), null)
            .setPositiveButton(getString(R.string.delete), (dialog, which) -> {
                deleting = true;
                selectionHeader();
                Context app = getApplicationContext();
                InkStore.worker.execute(() -> {
                    int failed = InboxRemoval.remove(app, ids);
                    runOnUiThread(() -> {
                        String message = failed == 0
                            ? getResources().getQuantityString(R.plurals.deleted, ids.size(), ids.size())
                            : getResources().getQuantityString(R.plurals.delete_failed, failed, failed);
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
        button.setText(active ? getString(R.string.favorited) : getString(R.string.favorite));
        button.setContentDescription(active ? getString(R.string.unfavorite) : getString(R.string.favorite));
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

    private String itemCount(int count) {
        return getResources().getQuantityString(R.plurals.items, count, count);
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
            filter.setText(selected[i] == null ? getString(facets[i]) : selected[i]);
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
        summary.setText(filtered ? getString(R.string.clear_filters) : itemCount(matches));
        summary.setEnabled(filtered && checked.isEmpty());
        if (matches == 0) {
            String hint = getString(R.string.files_empty);
            if (reviewing) hint = getString(R.string.marks_empty);
            if (favorites) hint = getString(R.string.favorites_empty);
            TextView empty = label(filtered ? getString(R.string.no_matches) : hint, 17, false);
            empty.setGravity(Gravity.CENTER);
            list.addView(empty, -1, dp(160));
        }
        if (reviewing) return;
        for (Map.Entry<String, List<JSONObject>> group : groups.entrySet()) {
            String day = group.getKey();
            boolean open = expanded.getOrDefault(day, favorites || day.equals(today) || selected[0] != null);
            String title = (day.equals(today) ? getString(R.string.today, day) : day)
                + "    " + itemCount(group.getValue().size());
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
        String kind = ext.length() <= 4 && name.contains(".") ? ext : getString(R.string.file);
        TextView type = label(note ? getString(R.string.note) : kind, 13, true);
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
            title.setContentDescription(getString(R.string.has_ink, name));
        }
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(title);
        String time = android.text.format.DateFormat.getTimeFormat(this).format(new Date(item.optLong("saved")));
        int pages = note ? prefs.getInt("pages_" + id, 1) : 0;
        String size = note ? getResources().getQuantityString(R.plurals.pages, pages, pages) :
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
        row.addView(favorite, dp(74), dp(52));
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
