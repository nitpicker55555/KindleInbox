package fun.puzhen.paperinbox;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Stable sender labels and filename suffixes are assigned before any filters are applied. */
final class Catalog {
    private final Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<String, String> devices = new HashMap<>();
    private final SharedPreferences prefs;

    Catalog(Context context) {
        prefs = Delivery.prefs(context);
        List<JSONObject> records = new ArrayList<>();
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            String key = entry.getKey();
            if (key.startsWith("source_")) devices.put(key.substring(7), entry.getValue().toString());
            if (!key.startsWith("item_")) continue;
            try {
                JSONObject item = new JSONObject(entry.getValue().toString());
                if (!item.optBoolean("note")) records.add(item);
            } catch (JSONException ignored) { }
        }
        // Old records retain their on-disk path, ID, page positions and annotations.
        records.sort(Comparator.comparingLong((JSONObject item) -> item.optLong("saved"))
            .thenComparing(item -> item.optString("id")));
        SharedPreferences.Editor changes = prefs.edit();
        for (JSONObject item : records) {
            String name = item.optString("name");
            if (item.has("display_name") && item.has("site")) {
                names.add(item.optString("display_name"));
                continue;
            }
            try {
                if (item.has("display_name")) names.add(item.optString("display_name"));
                else item.put("display_name", unique(name)).put("source", sender(item));
                item.put("site", WebSource.identifier(item, Delivery.file(context, item)));
                changes.putString("item_" + item.getString("id"), item.toString());
            } catch (JSONException ignored) { }
        }
        changes.apply();
    }

    private String sender(JSONObject item) {
        if (item.isNull("device_id") || item.isNull("device_name")) return "";
        String id = item.optString("device_id");
        String current = devices.get(id);
        if (current != null) return current;
        String name = item.optString("device_name");
        int index = 1;
        String label;
        do { label = name + " #" + index++; } while (devices.containsValue(label));
        devices.put(id, label);
        prefs.edit().putString("source_" + id, label).apply();
        return label;
    }

    private String unique(String name) {
        if (names.add(name)) return name;
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || name.length() - dot > 25) dot = name.length();
        String stem = name.substring(0, dot);
        String extension = name.substring(dot);
        for (int i = 2; ; i++) {
            String suffix = " (" + i + ")" + extension;
            while ((stem + suffix).getBytes(StandardCharsets.UTF_8).length > 255) {
                stem = stem.substring(0, stem.offsetByCodePoints(stem.length(), -1));
            }
            if (names.add(stem + suffix)) return stem + suffix;
        }
    }

    void assign(JSONObject row) throws JSONException {
        String original = row.getString("name");
        String name = unique(original);
        row.put("source", sender(row)).put("original_name", original)
            .put("name", name).put("display_name", name);
    }
}
