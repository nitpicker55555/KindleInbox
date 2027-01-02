package fun.puzhen.paperinbox;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.OpenableColumns;
import android.widget.Toast;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

final class BooksImport {
    static final int CHOOSE = 3;
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();

    static void choose(Activity activity) {
        if (Delivery.needsStorage(activity)) {
            activity.requestPermissions(new String[]{Delivery.STORAGE}, 1);
            return;
        }
        if (Build.VERSION.SDK_INT >= 29) {
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/pdf", "text/html", "image/*"});
            try {
                activity.startActivityForResult(picker, CHOOSE);
            } catch (ActivityNotFoundException unavailable) {
                Toast.makeText(activity, R.string.import_error, Toast.LENGTH_LONG).show();
            }
            return;
        }
        // VeraDroid's Android 7 image may lack a system picker. Only list top-level books.
        worker.execute(() -> {
            File books = new File(Environment.getExternalStorageDirectory(), "Books");
            File[] files = books.listFiles(f -> !f.isHidden() && f.isFile() && Reader.supports(f));
            if (files == null) files = new File[0];
            Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
            String[] names = new String[files.length];
            for (int i = 0; i < files.length; i++) names[i] = files[i].getName();
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                AlertDialog.Builder dialog = new AlertDialog.Builder(activity).setTitle(R.string.import_books);
                if (names.length == 0) dialog.setMessage(R.string.import_empty);
                else dialog.setItems(names, (d, index) -> copy(activity, new File(books, names[index]), null));
                dialog.setNegativeButton(R.string.cancel, null).show();
            });
        });
    }

    static void selected(Activity activity, Uri uri) {
        if (uri != null && "content".equals(uri.getScheme())) copy(activity, null, uri);
    }

    private static void copy(Activity activity, File file, Uri uri) {
        Context app = activity.getApplicationContext();
        worker.execute(() -> {
            int status = R.string.import_done;
            try {
                ContentResolver resolver = app.getContentResolver();
                String name;
                long size;
                if (file != null) {
                    File expected = new File(file.getParentFile().getCanonicalFile(), file.getName());
                    if (!file.isFile() || !expected.equals(file.getCanonicalFile())) throw new IOException();
                    name = file.getName();
                    size = file.length();
                } else {
                    String[] columns = {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
                    try (Cursor info = resolver.query(uri, columns, null, null, null)) {
                        if (info == null || !info.moveToFirst() || info.isNull(0)) throw new IOException();
                        name = info.getString(0);
                        size = info.getLong(1);
                    }
                }
                try (InputStream in = file != null ? new FileInputStream(file) : resolver.openInputStream(uri)) {
                    synchronized (SyncJob.class) {
                        new Delivery(app).importFile(name, size, in);
                    }
                }
            } catch (Delivery.Failure failure) {
                status = failure.message;
            } catch (Exception invalid) {
                status = R.string.import_error;
            }
            int message = status;
            activity.runOnUiThread(() -> {
                Toast.makeText(app, message, Toast.LENGTH_SHORT).show();
                if (message == R.string.import_done) Inbox.openImported();
            });
        });
    }
}
