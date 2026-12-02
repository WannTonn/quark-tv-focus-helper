package local.quark.focushelper;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        final PendingResult result = goAsync();
        final java.util.concurrent.atomic.AtomicBoolean finished = new java.util.concurrent.atomic.AtomicBoolean();
        Runnable finish = new Runnable() {
            public void run() { if (finished.compareAndSet(false, true)) result.finish(); }
        };
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(finish, 8000);
        Recovery.request(context, finish);
    }
}
