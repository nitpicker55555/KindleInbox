package fun.puzhen.paperinbox;

import android.content.*;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import android.widget.Toast;
import org.json.*;
import java.io.*;
import java.util.Locale;

/** Only grant a reader temporary access to one user-selected file. */
public final class Files extends ContentProvider {
    static File resolve(Context context, String id) {
        if (id == null || !id.matches("[0-9a-f]{32}")) return null;
        try {
            String record = Delivery.prefs(context).getString("item_" + id, "{}");
            File file = Delivery.file(context, new JSONObject(record));
            return file.isFile() ? file : null;
        } catch (JSONException invalid) {
            return null;
        }
    }

    static void open(Context context, String id) {
        Uri uri = Uri.parse("content://fun.puzhen.paperinbox.files/" + id);
        Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, context.getContentResolver().getType(uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            context.startActivity(view);
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(DirectInk::fullRefresh, 750);
        } catch (ActivityNotFoundException error) {
            Toast.makeText(context, context.getString(R.string.missing_app), Toast.LENGTH_LONG).show();
        }
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) {
        File file = resolve(getContext(), uri.getLastPathSegment());
        if (file == null) return null;
        String name = file.getName();
        String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.US);
        String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return type == null ? "application/octet-stream" : type;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File file = resolve(getContext(), uri.getLastPathSegment());
        if (file == null || !mode.equals("r")) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] columns, String selection, String[] args, String order) {
        File file = resolve(getContext(), uri.getLastPathSegment());
        if (file == null) return null;
        if (columns == null) columns = new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor result = new MatrixCursor(columns);
        MatrixCursor.RowBuilder row = result.newRow();
        for (String key : columns) {
            if (OpenableColumns.DISPLAY_NAME.equals(key)) row.add(file.getName());
            else if (OpenableColumns.SIZE.equals(key)) row.add(file.length());
            else row.add(null);
        }
        return result;
    }

    @Override public int delete(Uri uri, String where, String[] args) { throw new UnsupportedOperationException(); }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues v, String where, String[] args) { throw new UnsupportedOperationException(); }
}
