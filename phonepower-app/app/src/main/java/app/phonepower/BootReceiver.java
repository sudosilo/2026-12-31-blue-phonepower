package app.phonepower;

import android.content.*;

/** Starts checking in again after a restart, if it was on before. */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())) return;
        SharedPreferences p = Phone.prefs(c);
        if (p.getBoolean("on", false) && p.contains("token")) MeterService.start(c, null);
    }
}
