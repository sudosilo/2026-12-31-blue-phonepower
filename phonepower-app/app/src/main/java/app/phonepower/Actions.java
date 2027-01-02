package app.phonepower;

import android.content.*;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.*;
import android.view.KeyEvent;

/** Runs one master-control action on this phone. Blue's fleet only; each phone shows it is in the fleet. */
final class Actions {
    /** Returns a short word for the note line, or null to leave the note alone. */
    static String run(Context c, String action, String param) {
        try {
            switch (action) {
                case "torch_on":  torch(c, true);  return "light on";
                case "torch_off": torch(c, false); return "light off";
                case "vol_up":   vol(c, AudioManager.ADJUST_RAISE); return "volume up";
                case "vol_down": vol(c, AudioManager.ADJUST_LOWER); return "volume down";
                case "mute":     vol(c, AudioManager.ADJUST_MUTE);   return "muted";
                case "unmute":   vol(c, AudioManager.ADJUST_UNMUTE); return "unmuted";
                case "media_play": media(c, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); return "play/pause";
                case "media_next": media(c, KeyEvent.KEYCODE_MEDIA_NEXT);       return "next track";
                case "media_prev": media(c, KeyEvent.KEYCODE_MEDIA_PREVIOUS);   return "previous track";
                case "vibrate": vibrate(c);       return "buzzed";
                case "ring":    ring(c);          return "ringing";
                case "lock":    return PhonePowerA11y.lock() ? "locked" : "lock needs accessibility";
                case "wake":    wake(c);          return "woke screen";
                case "open":    return open(c, param) ? "opened" : "could not open";
                case "camera_back":  CaptureService.start(c, "photo", "back");  return "photo, back";
                case "camera_front": CaptureService.start(c, "photo", "front"); return "photo, front";
                case "rec_start": CaptureService.start(c, "rec", param); return "recording";
                case "rec_stop":  CaptureService.stopRecording(c);       return "recording saved";
            }
        } catch (SecurityException e) { return "needs a permission"; }
        catch (Exception e) { return "control failed"; }
        return null;
    }

    private static void torch(Context c, boolean on) throws Exception {
        CameraManager m = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
        for (String id : m.getCameraIdList()) {
            Boolean has = m.getCameraCharacteristics(id).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE);
            if (Boolean.TRUE.equals(has)) { m.setTorchMode(id, on); return; }
        }
    }
    private static void vol(Context c, int dir) {
        AudioManager a = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        a.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI);
    }
    private static void media(Context c, int key) {
        AudioManager a = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        a.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
        a.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
    }
    private static void vibrate(Context c) {
        Vibrator v;
        if (Build.VERSION.SDK_INT >= 31) v = ((VibratorManager) c.getSystemService(Context.VIBRATOR_MANAGER_SERVICE)).getDefaultVibrator();
        else v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
        if (v == null) return;
        if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(800, VibrationEffect.DEFAULT_AMPLITUDE));
        else v.vibrate(800);
    }
    /** A loud find-my-phone tone for a few seconds, even on silent, so Blue can locate a phone. */
    private static void ring(Context c) {
        try {
            Uri u = android.media.RingtoneManager.getActualDefaultRingtoneUri(c, android.media.RingtoneManager.TYPE_RINGTONE);
            final android.media.Ringtone r = android.media.RingtoneManager.getRingtone(c, u);
            if (Build.VERSION.SDK_INT >= 28) r.setAudioAttributes(new android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_ALARM).build());
            r.play();
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() { public void run() { try { r.stop(); } catch (Exception e) {} } }, 5000);
        } catch (Exception e) {}
    }
    private static void wake(Context c) {
        PowerManager p = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        PowerManager.WakeLock w = p.newWakeLock(PowerManager.FULL_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP | PowerManager.ON_AFTER_RELEASE, "phonepower:wake");
        w.acquire(3000);
    }
    /** Opens a web link, or an installed app by its package name. */
    private static boolean open(Context c, String param) {
        if (param == null || param.isEmpty()) return false;
        Intent i;
        if (param.startsWith("http://") || param.startsWith("https://")) i = new Intent(Intent.ACTION_VIEW, Uri.parse(param));
        else { i = c.getPackageManager().getLaunchIntentForPackage(param); if (i == null) return false; }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (PhonePowerA11y.launch(i)) return true;       // reliable on newer Android
        try { c.startActivity(i); return true; } catch (Exception e) { return false; }
    }
}
