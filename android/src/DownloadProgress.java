package fun.puzhen.paperinbox;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.widget.ProgressBar;

// Keep the current download across transitions between the inbox and reader.
final class DownloadProgress extends ProgressBar {
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static DownloadProgress visible;
    private static String filename;
    private static int percent;
    private final Runnable refreshLabel;

    DownloadProgress(Context context, Runnable refreshLabel) {
        super(context, null, android.R.attr.progressBarStyleHorizontal);
        this.refreshLabel = refreshLabel;
        setMax(100);
        setProgressTintList(ColorStateList.valueOf(Color.BLACK));
        setVisibility(GONE);
    }

    static void update(String name, int value) {
        main.post(() -> {
            filename = name;
            percent = value;
            if (visible != null) visible.refresh();
        });
    }

    void resume() {
        visible = this;
        refresh();
    }

    void pause() {
        if (visible == this) visible = null;
    }

    private void refresh() {
        setVisibility(filename == null ? GONE : VISIBLE);
        setProgress(percent);
        refreshLabel.run();
    }

    String label(boolean includeName) {
        if (filename == null) return null;
        String state = percent == 100 ? getContext().getString(R.string.verifying) : getContext().getString(R.string.receiving, percent);
        return includeName ? state + "  ·  " + filename : state;
    }
}
