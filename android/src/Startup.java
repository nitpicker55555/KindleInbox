package fun.puzhen.paperinbox;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class Startup extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (!Delivery.needsStorage(context)) SyncJob.schedule(context, true);
    }
}
