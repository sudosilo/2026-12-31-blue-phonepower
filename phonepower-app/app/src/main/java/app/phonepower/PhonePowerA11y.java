package app.phonepower;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.Build;
import android.view.accessibility.AccessibilityEvent;

/** Optional. When Blue turns it on for a phone, it lets the fleet lock the screen and open apps reliably.
 *  Every other control works without it. */
public class PhonePowerA11y extends AccessibilityService {
    private static PhonePowerA11y live;

    @Override protected void onServiceConnected() { live = this; }
    @Override public void onDestroy() { if (live == this) live = null; super.onDestroy(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}

    static boolean lock() {
        if (live == null || Build.VERSION.SDK_INT < 28) return false;
        return live.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
    }
    static boolean launch(Intent i) {
        if (live == null) return false;
        try { live.startActivity(i); return true; } catch (Exception e) { return false; }
    }
    static boolean on() { return live != null; }
}
