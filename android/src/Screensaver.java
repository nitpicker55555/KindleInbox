package fun.puzhen.paperinbox;

import android.app.Activity;
import android.graphics.*;
import android.media.ExifInterface;
import android.os.Environment;
import android.widget.Toast;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

/** VeraHome reads Screensaver/.vd-saver each time the device goes to sleep. */
final class Screensaver {
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();

    // Preview and output share the same center and zoom relative to the full screen.
    static final class Crop {
        float x = .5f, y = .5f, zoom = 1;
        int color = Color.WHITE;
        final Matrix rotation;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);

        Crop(File file) {
            rotation = orientation(file);
            ColorMatrix gray = new ColorMatrix();
            gray.setSaturation(0);
            paint.setColorFilter(new ColorMatrixColorFilter(gray));
        }

        RectF bounds(Bitmap image) {
            RectF bounds = new RectF(0, 0, image.getWidth(), image.getHeight());
            rotation.mapRect(bounds);
            return bounds;
        }

        void draw(Canvas canvas, Bitmap image, RectF frame) {
            RectF bounds = bounds(image);
            float scale = zoom * Math.min(frame.width() / bounds.width(), frame.height() / bounds.height());
            Matrix transform = new Matrix(rotation);
            transform.postTranslate(-bounds.centerX(), -bounds.centerY());
            transform.postScale(scale, scale);
            transform.postTranslate(frame.left + frame.width() * x, frame.top + frame.height() * y);
            canvas.save();
            canvas.clipRect(frame);
            canvas.drawColor(color);
            canvas.drawBitmap(image, transform, paint);
            canvas.restore();
        }
    }

    static void set(Activity activity, File file, int width, int height, Crop crop) {
        Toast.makeText(activity, activity.getString(R.string.wallpaper_busy), Toast.LENGTH_SHORT).show();
        worker.execute(() -> {
            try {
                save(file, width, height, crop);
                activity.runOnUiThread(() -> Toast.makeText(activity, activity.getString(R.string.wallpaper_saved), Toast.LENGTH_LONG).show());
            } catch (IOException | RuntimeException | OutOfMemoryError failure) {
                activity.runOnUiThread(() -> Toast.makeText(activity, activity.getString(R.string.wallpaper_failed), Toast.LENGTH_LONG).show());
            }
        });
    }

    private static void save(File file, int width, int height, Crop crop) throws IOException {
        File folder = new File(Environment.getExternalStorageDirectory(), "Screensaver");
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException();
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), options);
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > height * Math.min(3, crop.zoom + .5f)
                || (long) (options.outWidth / options.inSampleSize) * (options.outHeight / options.inSampleSize) > 8000000) {
            options.inSampleSize *= 2;
        }
        Bitmap image = BitmapFactory.decodeFile(file.getPath(), options);
        if (image == null) throw new IOException();
        Bitmap page = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565);
        try {
            crop.draw(new Canvas(page), image, new RectF(0, 0, width, height));
            String name = "KindlePush-" + file.getParentFile().getName() + ".png";
            replace(new File(folder, name), out -> {
                if (!page.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException();
            });
            String choice = "mode=one\nfile=sd/" + name + "\n";
            replace(new File(folder, ".vd-saver"), out -> out.write(choice.getBytes(StandardCharsets.UTF_8)));
        } finally {
            image.recycle();
            page.recycle();
        }
    }

    private static Matrix orientation(File file) {
        Matrix result = new Matrix();
        try {
            int code = new ExifInterface(file.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
            if (code == 3 || code == 4) result.setRotate(180);
            if (code == 5 || code == 6) result.setRotate(90);
            if (code == 7 || code == 8) result.setRotate(-90);
            if (code == 2 || code == 4 || code == 5 || code == 7) result.postScale(-1, 1);
        } catch (IOException ignored) { } // Images without EXIF use their native orientation.
        return result;
    }

    private interface Writer { void write(FileOutputStream out) throws IOException; }

    private static void replace(File target, Writer writer) throws IOException {
        File temp = File.createTempFile(".kindle-", ".tmp", target.getParentFile());
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                writer.write(out);
                out.getFD().sync();
            }
            if (!temp.renameTo(target)) throw new IOException();
        } finally {
            temp.delete();
        }
    }
}
