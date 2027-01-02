package fun.puzhen.paperinbox;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.SQLException;
import java.io.File;
import java.io.IOException;
import java.util.*;
import org.json.*;

/** Only a receipt (task ID and checksum) survives a local deletion. */
final class InboxRemoval {
    static void resume(Context context) {
        SharedPreferences prefs = Delivery.prefs(context);
        Set<String> interrupted = new HashSet<>();
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith("item_") && prefs.contains("removed_" + key.substring(5))) {
                interrupted.add(key.substring(5));
            }
        }
        if (!interrupted.isEmpty()) InkStore.worker.execute(() -> remove(context, interrupted));
    }

    private static File document(Context context, JSONObject item) throws IOException, JSONException {
        if (item.optBoolean("note")) return null;
        File root = Delivery.root(context);
        if (Delivery.needsStorage(context) || root == null || !root.isDirectory()) {
            throw new IOException(context.getString(R.string.directory_access));
        }
        File file = Delivery.file(context, item);
        File folder = file.getParentFile();
        if (!folder.getCanonicalFile().equals(new File(root.getCanonicalFile(), item.getString("id")))) {
            throw new IOException(context.getString(R.string.invalid_directory));
        }
        return file;
    }

    static int remove(Context context, Set<String> ids) {
        // Both LAN and queued receipts take this lock when changing the catalog.
        synchronized (SyncJob.class) {
            SharedPreferences prefs = Delivery.prefs(context);
            Map<String, JSONObject> items = new LinkedHashMap<>();
            SharedPreferences.Editor start = prefs.edit();
            for (String id : ids) {
                String entry = prefs.getString("item_" + id, null);
                if (entry == null) continue;
                try {
                    JSONObject item = new JSONObject(entry);
                    if (!id.equals(item.getString("id"))) continue;
                    items.put(id, item);
                    start.putString("removed_" + id, item.optString("sha256"));
                } catch (JSONException ignored) { }
            }
            // Commit the confirmed intent before unlinking. An interruption leaves
            // both keys present, so the next launch can finish the cleanup.
            if (!start.commit()) {
                SharedPreferences.Editor undo = prefs.edit();
                for (String id : items.keySet()) undo.remove("removed_" + id);
                undo.apply();
                return ids.size();
            }
            SharedPreferences.Editor finish = prefs.edit();
            int failures = ids.size() - items.size();
            try (InkStore store = new InkStore(context)) {
                for (Map.Entry<String, JSONObject> entry : items.entrySet()) {
                    String id = entry.getKey();
                    JSONObject item = entry.getValue();
                    try {
                        File file = document(context, item);
                        store.deleteDocument(id, file);
                        if (file == null) finish.remove("removed_" + id);
                        else {
                            // The file is gone. Leaving an empty directory is harmless.
                            try { file.getParentFile().delete(); } catch (SecurityException ignored) { }
                        }
                        finish.remove("item_" + id).remove("favorite_" + id).remove("tags_" + id)
                            .remove("page_" + id).remove("pages_" + id).remove("zoom_" + id)
                            .remove("pdf_compat_" + id).remove("ai_full_" + id)
                            .remove("read_at_" + id).remove("read_ms_" + id);
                        if (id.equals(prefs.getString("pending", null))) finish.remove("pending");
                    } catch (IOException | SecurityException | JSONException | SQLException failure) {
                        finish.remove("removed_" + id);
                        failures++;
                    }
                }
            }
            return finish.commit() ? failures : ids.size();
        }
    }
}
