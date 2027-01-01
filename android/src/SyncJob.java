package fun.puzhen.paperinbox;

import android.app.KeyguardManager;
import android.app.job.*;
import android.content.*;
import android.os.*;
import java.util.concurrent.*;
import fun.puzhen.paper.Pairing;

public final class SyncJob extends JobService {
    private static final int POLL = 100;
    private static final int WATCH = 101;
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private JobParameters active;
    private Future<?> running;

    static void schedule(Context context, boolean immediate) {
        if (!Pairing.configured(context)) return;
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        ComponentName name = new ComponentName(context, SyncJob.class);
        if (scheduler.getPendingJob(WATCH) == null) {
            scheduler.schedule(new JobInfo.Builder(WATCH, name).setPersisted(true)
                .setPeriodic(15 * 60_000L).build());
        }
        JobInfo.Builder next = new JobInfo.Builder(POLL, name).setPersisted(true);
        if (immediate) {
            next.setOverrideDeadline(0);
        } else {
            next.setMinimumLatency(60_000L);
            if (context.getSystemService(PowerManager.class).isInteractive()) {
                next.setOverrideDeadline(90_000L);
            }
        }
        scheduler.schedule(next.build());
    }

    static void openPending(Context context) {
        SharedPreferences prefs = Delivery.prefs(context);
        String id = prefs.getString("pending", null);
        if (id == null || !prefs.getBoolean("auto", true) || Reader.writing() || Inbox.selecting()) return;
        if (!context.getSystemService(PowerManager.class).isInteractive() ||
                context.getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
        // Reader clears the pending flag itself once its activity is actually on screen.
        context.startActivity(new Intent(context, Reader.class).putExtra("id", id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    static synchronized boolean runSync(Context context) {
        if (!Pairing.configured(context) || Delivery.needsStorage(context)) return false;
        if (!(context instanceof LiveInbox)) LiveInbox.start(context);
        if (!Pairing.relay(context)) return true;
        SharedPreferences prefs = Delivery.prefs(context);
        prefs.edit().putString("status", "sync_running").apply();
        int message = 0;
        String detail = "";
        try {
            new Delivery(context).sync();
        } catch (java.net.UnknownHostException | java.net.ConnectException | java.net.SocketTimeoutException e) {
            message = R.string.sync_offline;
        } catch (Delivery.Failure e) {
            message = e.message;
            detail = e.detail;
        } catch (Exception e) {
            message = R.string.sync_error;
            detail = e.getClass().getSimpleName();
        }
        String status = message == 0 ? "" : context.getResources().getResourceEntryName(message);
        prefs.edit().putString("status", status).putString("status_detail", detail).apply();
        return status.isEmpty();
    }

    static void manual(Context context) {
        Context app = context.getApplicationContext();
        worker.execute(() -> {
            runSync(app);
            new Handler(Looper.getMainLooper()).post(() -> openPending(app));
        });
    }

    @Override public boolean onStartJob(JobParameters params) {
        int id = params.getJobId();
        if (id == WATCH) {
            if (getSystemService(JobScheduler.class).getPendingJob(POLL) == null) schedule(this, true);
            return false;
        }
        active = params;
        running = worker.submit(() -> {
            if (!LiveInbox.active && getSystemService(PowerManager.class).isInteractive()) runSync(this);
            if (Thread.currentThread().isInterrupted()) return;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (active != params) return;
                active = null;
                jobFinished(params, false);
                schedule(this, false);
                openPending(this);
            });
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        if (active != null && active.getJobId() == params.getJobId()) {
            active = null;
            running.cancel(true);
        }
        return true;
    }
}
