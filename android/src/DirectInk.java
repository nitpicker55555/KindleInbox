package fun.puzhen.paperinbox;

import android.graphics.Rect;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Scope VeraDroid's transient Wacom overlay to the focused page, in screen pixels. */
final class DirectInk {
    private static final String BRIDGE = "/dev/kfb/";
    private final Rect active = new Rect();
    private int activeRadius;

    int strokeWidthPixels(int displayWidth) {
        // VeraDroid 2.0.221 adds a pixel to the fixed radius on wide panels.
        // Its brush spans both endpoints of [-radius, radius].
        int radius = activeRadius + (displayWidth >= 1600 ? 1 : 0);
        return 2 * radius + 1;
    }

    boolean ready() {
        try (FileInputStream state = new FileInputStream(BRIDGE + "stylus_ready")) {
            return state.read() == '1';
        } catch (IOException | SecurityException unavailable) {
            return false;
        }
    }

    static void fullRefresh() {
        send("FULL\n");
    }

    private static boolean send(String commands) {
        byte[] bytes = commands.getBytes(StandardCharsets.US_ASCII);
        FileDescriptor fd = null;
        try {
            // Never wait for an absent display process. Send both commands atomically.
            fd = Os.open(BRIDGE + "epd.fifo", OsConstants.O_WRONLY | OsConstants.O_NONBLOCK
                | OsConstants.O_NOFOLLOW, 0);
            if (!OsConstants.S_ISFIFO(Os.fstat(fd).st_mode)) return false;
            return Os.write(fd, bytes, 0, bytes.length) == bytes.length;
        } catch (ErrnoException | IOException | SecurityException unavailable) {
            return false;
        } finally {
            if (fd != null) {
                try { Os.close(fd); } catch (ErrnoException ignored) { }
            }
        }
    }

    boolean enable(Rect bounds, int radius) {
        if (bounds.isEmpty() || !ready()) {
            disable();
            return false;
        }
        int size = Math.max(1, Math.min(6, radius));
        if (active.equals(bounds) && activeRadius == size) return true;
        String clip = bounds.left + " " + bounds.top + " " + bounds.right + " " + bounds.bottom;
        if (send("STYLUS_TOOL 2 " + size + "\nSTYLUS_RECT " + clip + "\n")) {
            active.set(bounds);
            activeRadius = size;
            return true;
        }
        disable();
        return false;
    }

    void disable() {
        if (active.isEmpty()) return;
        if (send("STYLUS_RECT 0 0 0 0\nSTYLUS_TOOL 0 2\n")) active.setEmpty();
    }
}
