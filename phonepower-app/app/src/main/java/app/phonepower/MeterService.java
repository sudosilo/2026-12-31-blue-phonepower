package app.phonepower;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import org.json.*;

/** Checks in with the fleet, reports speed, and runs the master controls Blue sends from the page. */
public class MeterService extends Service implements Runnable {
    static final String TEST = "app.phonepower.TEST";
    static final double HOT = 42, LOW = 20;
    static volatile String status = "Stopped. This phone is not being counted.";
    static volatile boolean running;

    private final Object bell = new Object();
    private volatile boolean stop;
    private boolean testNow;
    private Thread loop;
    private PowerManager.WakeLock wake;
    private String shown = "";

    static void start(Context c, String action) {
        Intent i = new Intent(c, MeterService.class).setAction(action);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, note(status), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(1, note(status));
        if (!Phone.prefs(this).getBoolean("on", false)) { stopSelf(); return START_NOT_STICKY; }
        synchronized (bell) { if (i != null && TEST.equals(i.getAction())) testNow = true; bell.notifyAll(); }
        if (loop == null) {
            wake = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "phonepower:meter");
            wake.acquire();
            running = true; status = "Connecting.";
            loop = new Thread(this, "phonepower"); loop.start();
        }
        return START_STICKY;
    }
    @Override public void onDestroy() {
        stop = true; running = false; status = "Stopped. This phone is not being counted.";
        synchronized (bell) { bell.notifyAll(); }
        if (wake != null && wake.isHeld()) wake.release();
        super.onDestroy();
    }

    private Notification note(String text) {
        NotificationManager m = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            m.createNotificationChannel(new NotificationChannel("meter", "Phone Power running", NotificationManager.IMPORTANCE_LOW));
            b = new Notification.Builder(this, "meter");
        } else b = new Notification.Builder(this);
        return b.setSmallIcon(R.drawable.ic_note).setColor(0xFF1660D8).setContentTitle("Phone Power").setContentText(text).setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0)).build();
    }
    private void say(String s) {
        if (stop) return;
        status = s;
        if (!s.equals(shown)) { shown = s; ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(1, note(s)); }
    }

    private JSONObject report(JSONObject extra, boolean busy, String note) throws Exception {
        double[] b = Phone.battery(this);
        JSONObject p = extra == null ? new JSONObject() : extra;
        p.put("source", "app").put("busy", busy).put("charging", b[2] > 0).put("note", note);
        p.put("since", Phone.prefs(this).getLong("act", 0));
        if (b[0] >= 0) p.put("battery", b[0]);
        p.put("battery_wh", Phone.wattHours(this));
        if (b[1] >= 0) p.put("temp", b[1]);
        return Api.call("report", new JSONObject().put("p_token", Phone.prefs(this).getString("token", "")).put("p", p));
    }
    private String hold() {
        double[] b = Phone.battery(this);
        if (b[1] >= HOT) return "too hot to test";
        if (b[0] >= 0 && b[0] <= LOW && b[2] == 0) return "battery low";
        return "";
    }

    /** Some old graphics drivers freeze or crash. A mark is left before the test, so a bad chip is tried once and then skipped. */
    private Gpu gpu(SharedPreferences prefs) throws InterruptedException {
        final Gpu[] got = { new Gpu() };
        if (prefs.getBoolean("gpu_bad", false)) { got[0].name = "could not finish the test"; return got[0]; }
        prefs.edit().putBoolean("gpu_bad", true).commit();
        Thread t = new Thread(new Runnable() { public void run() {
            try { got[0] = Gpu.measure(); } catch (RuntimeException e) { Gpu g = new Gpu(); g.name = "test did not run"; got[0] = g; }
        } }, "phonepower-gpu");
        t.setDaemon(true); t.start(); t.join(30000);
        if (t.isAlive()) { Gpu g = new Gpu(); g.name = "could not finish the test"; return g; }
        prefs.edit().putBoolean("gpu_bad", false).commit();
        return got[0];
    }

    /** Runs each control the page sent, oldest first, and remembers the last id so none runs twice. */
    private void doActions(JSONArray acts) {
        if (acts == null) return;
        long last = Phone.prefs(this).getLong("act", 0);
        for (int i = 0; i < acts.length(); i++) {
            JSONObject a = acts.optJSONObject(i); if (a == null) continue;
            long id = a.optLong("id"); if (id <= last) continue;
            String word = Actions.run(this, a.optString("action"), a.optString("param", ""));
            last = id; Phone.prefs(this).edit().putLong("act", last).apply();
            if (word != null) { say(word); try { report(null, false, word); } catch (Exception e) {} }
        }
    }

    @Override public void run() {
        SharedPreferences prefs = Phone.prefs(this);
        long done = prefs.getLong("ask", 0);
        long wait = 10000;
        while (!stop) {
            try {
                String hold = hold();
                JSONObject r = report(null, false, hold);
                wait = 10000;
                long ask = r.optLong("ask");
                boolean paused = r.optBoolean("paused"), test;
                prefs.edit().putString("name", r.optString("name")).apply();
                synchronized (bell) { test = testNow || ask > done; if (!paused && hold.isEmpty()) testNow = false; }
                say(paused ? "Paused from the fleet page." : !hold.isEmpty() ? "Connected, " + hold + "." : "Connected and counted.");
                doActions(r.optJSONArray("actions"));
                if (test && !paused && hold.isEmpty() && !stop) {
                    say("Running the speed test.");
                    report(null, true, "");
                    int cores = Phone.cores();
                    double cpu = Hasher.measure(cores, 3000);
                    JSONObject p = new JSONObject().put("cpu", Math.round(cpu)).put("cores", cores).put("cpu_name", Phone.cpuName())
                        .put("model", Phone.model()).put("cpu_hz", Phone.cpuHz()).put("gpu_hz", Phone.gpuHz());
                    prefs.edit().putLong("cpu", Math.round(cpu)).apply();
                    report(p, true, "");
                    Gpu g = gpu(prefs);
                    prefs.edit().putLong("gpu", Math.round(g.speed)).putString("gpu_name", g.name).apply();
                    report(new JSONObject().put("gpu", Math.round(g.speed)).put("gpu_name", g.name), false, "");
                    done = ask; prefs.edit().putLong("ask", done).apply();
                    say("Connected and counted.");
                }
            } catch (Api.Refused e) {
                if (e.status == 401) {
                    prefs.edit().clear().apply();
                    say("This phone was removed from the fleet.");
                    stop = true; stopSelf(); return;
                }
                say(e.getMessage()); wait = Math.min(wait * 2, 120000);
            } catch (Exception e) { say("No connection. Trying again."); wait = Math.min(wait * 2, 120000); }
            synchronized (bell) { if (!stop && !testNow) try { bell.wait(wait); } catch (InterruptedException e) { return; }
                else if (!stop) try { bell.wait(2000); } catch (InterruptedException e) { return; } }
        }
    }
}
