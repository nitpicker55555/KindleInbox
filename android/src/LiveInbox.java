package fun.puzhen.paperinbox;

import android.app.*;
import android.content.*;
import android.os.*;
import fun.puzhen.paper.Pairing;

/** Keep one authenticated long poll open while the Kindle is awake. */
public final class LiveInbox extends Service {
    static volatile boolean active;
    private final HandlerThread thread = new HandlerThread("Inbox listener");
    private final Handler main = new Handler(Looper.getMainLooper());
    private Handler network;
    private int retrySeconds = 2;
    private volatile boolean closed;
    private LocalDelivery local;
    private final Runnable check = this::checkInbox;
    private final Runnable listen = this::listenForChanges;

    static void start(Context context) {
        Intent intent = new Intent(context, LiveInbox.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent);
            else context.startService(intent);
        } catch (IllegalStateException restricted) {
            // The persisted SyncJob also works when foreground services are restricted.
        }
    }

    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_USER_PRESENT.equals(intent.getAction())) {
                SyncJob.openPending(context);
            } else if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                startLocal();
                SyncJob.manual(context);
                network.removeCallbacks(check);
                network.post(listen);
            } else {
                if (local != null) local.shutdown();
                network.removeCallbacksAndMessages(null);
            }
        }
    };

    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        showNotification();
    }

    private void showNotification() {
        Notification.Builder notification;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel("inbox", getString(R.string.channel), NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
            notification = new Notification.Builder(this, channel.getId());
        } else {
            notification = new Notification.Builder(this).setPriority(Notification.PRIORITY_LOW);
        }
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, Inbox.class), PendingIntent.FLAG_IMMUTABLE);
        startForeground(1, notification.setSmallIcon(getApplicationInfo().icon).setContentIntent(open)
            .setOngoing(true).setShowWhen(false).setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notification)).build());
    }

    @Override public void onCreate() {
        super.onCreate();
        showNotification();
        thread.start();
        network = new Handler(thread.getLooper());
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(screen, filter);
        active = true;
        startLocal();
        if (Pairing.relay(this)) network.post(check);
    }

    private boolean awake() {
        return !closed && getSystemService(PowerManager.class).isInteractive();
    }

    private void startLocal() {
        if (!awake() || (local != null && local.isAlive() && !local.isInterrupted())) return;
        try {
            local = new LocalDelivery(this);
            local.start();
        } catch (Exception unavailable) {
            local = null;
        }
    }

    private void listenForChanges() {
        network.removeCallbacks(listen);
        if (!awake() || !Pairing.relay(this)) return;
        try {
            boolean pending = new Delivery(this).waitForJobs();
            if (!awake()) return;
            if (pending) {
                checkInbox();
            } else {
                retrySeconds = 2;
                Delivery.prefs(this).edit().putLong("last", System.currentTimeMillis()).apply();
                network.post(listen);
            }
        } catch (Exception offline) {
            retry();
        }
    }

    private void checkInbox() {
        if (!awake()) return;
        if (SyncJob.runSync(this)) {
            main.post(() -> SyncJob.openPending(this));
            network.post(listen);
        } else {
            retry();
        }
    }

    private void retry() {
        if (!awake()) return;
        network.removeCallbacks(check);
        network.postDelayed(check, retrySeconds * 1000L);
        retrySeconds = Math.min(30, retrySeconds * 2);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        active = false;
        closed = true;
        if (local != null) local.shutdown();
        unregisterReceiver(screen);
        thread.quitSafely();
        super.onDestroy();
    }
}
