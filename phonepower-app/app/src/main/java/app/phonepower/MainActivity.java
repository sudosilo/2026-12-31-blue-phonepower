package app.phonepower;

import android.app.*;
import android.content.*;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final int BLUE = 0xFF1660D8, INK = 0xFF0D2238, SOFT = 0xFF4A6078, MINT = 0xFF0B8F69, RED = 0xFFB3261E;
    private final Handler h = new Handler(Looper.getMainLooper());
    private LinearLayout joinBox, meterBox;
    private EditText code, name;
    private Button onoff, join, battery, perms;
    private TextView title, status, cpu, gpu, info;
    private boolean busy;
    private final Runnable tick = new Runnable() { public void run() { draw(); h.postDelayed(this, 1000); } };

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private TextView text(ViewGroup to, String s, int size, int color, boolean bold, int lines) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(color); t.setPadding(0, dp(4), 0, dp(4));
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        if (lines > 0) t.setLines(lines);
        to.addView(t, new LinearLayout.LayoutParams(-1, -2));
        return t;
    }
    private Button button(ViewGroup to, String s, int fill, int color, View.OnClickListener l) {
        Button b = new Button(this);
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill); g.setCornerRadius(dp(12)); g.setStroke(dp(1), fill == 0xFFFFFFFF ? 0xFFC8DAEE : fill);
        b.setBackground(g); b.setStateListAnimator(null); b.setAllCaps(false); b.setText(s); b.setTextSize(17); b.setTextColor(color); b.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(56)); p.topMargin = dp(10);
        to.addView(b, p);
        return b;
    }
    private EditText field(ViewGroup to, String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint); e.setInputType(type); e.setTextSize(18); e.setTextColor(INK); e.setSingleLine();
        to.addView(e, new LinearLayout.LayoutParams(-1, dp(58)));
        return e;
    }
    private LinearLayout box(ViewGroup to) {
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL);
        to.addView(l, new LinearLayout.LayoutParams(-1, -2));
        return l;
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ScrollView sc = new ScrollView(this); sc.setBackgroundColor(0xFFEDF4FC);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(20), dp(20), dp(120));
        sc.addView(root);
        text(root, "PHONE//POWER", 24, BLUE, true, 1).setTypeface(Typeface.MONOSPACE, Typeface.BOLD);

        joinBox = box(root);
        text(joinBox, "Join a fleet", 22, INK, true, 1);
        text(joinBox, "Only join if you own this phone or its owner said yes. It reports speed, chip names, battery level and battery temperature to the fleet owner, who can tell it to test, pause or resume. A notice stays up the whole time it is on.", 16, SOFT, false, 0);
        code = field(joinBox, "Code from the fleet page", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        name = field(joinBox, "Call this phone", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setText(Build.MODEL);
        join = button(joinBox, "Join", BLUE, 0xFFFFFFFF, new View.OnClickListener() { public void onClick(View v) { enter(false, code.getText().toString()); } });

        text(joinBox, "Do not use this app for", 18, INK, true, 1).setPadding(0, dp(22), 0, 0);
        text(joinBox, "Fake ad views or ad clicks\nFake video views\nFake song plays or streams\nFake survey answers", 16, RED, true, 0);

        meterBox = box(root);
        title = text(meterBox, "", 22, INK, true, 1);
        status = text(meterBox, "", 16, SOFT, false, 2);
        onoff = button(meterBox, "Start", BLUE, 0xFFFFFFFF, new View.OnClickListener() { public void onClick(View v) { power(!MeterService.running); } });
        button(meterBox, "Test now", 0xFFFFFFFF, INK, new View.OnClickListener() { public void onClick(View v) {
            Phone.prefs(MainActivity.this).edit().putBoolean("on", true).apply(); MeterService.start(MainActivity.this, MeterService.TEST); } });
        battery = button(meterBox, "Allow running with the screen off", 0xFFFFFFFF, INK, new View.OnClickListener() { public void onClick(View v) { background(); } });
        perms = button(meterBox, "Allow camera and mic", 0xFFFFFFFF, INK, new View.OnClickListener() { public void onClick(View v) { askMedia(); } });
        button(meterBox, "Turn on screen controls", 0xFFFFFFFF, INK, new View.OnClickListener() { public void onClick(View v) {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); } catch (Exception e) { toast("No accessibility settings on this phone."); }
        } });
        button(meterBox, "Leave fleet", 0xFFFFFFFF, RED, new View.OnClickListener() { public void onClick(View v) { leave(); } });
        text(meterBox, "CPU", 14, SOFT, true, 1).setPadding(0, dp(18), 0, 0);
        cpu = text(meterBox, "", 32, BLUE, true, 1);
        text(meterBox, "GPU", 14, SOFT, true, 1);
        gpu = text(meterBox, "", 32, MINT, true, 1);
        info = text(meterBox, "", 15, SOFT, false, 0);
        setContentView(sc);
        draw(); link(getIntent());
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); link(i); }
    @Override protected void onResume() { super.onResume();
        SharedPreferences p = Phone.prefs(this);
        if (p.contains("token") && p.getBoolean("on", false) && !MeterService.running) MeterService.start(this, null);
        h.post(tick); }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(tick); }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    /** Links look like phonepower://join/CODE or phonepower://move/CODE. Both wait for a tap on a button here. */
    private void link(Intent i) {
        Uri u = i == null ? null : i.getData();
        if (u == null || !"phonepower".equals(u.getScheme()) || u.getLastPathSegment() == null) return;
        final String c = u.getLastPathSegment(), what = u.getHost();
        i.setData(null);
        if (!c.matches("[A-Za-z0-9]{1,64}")) return;
        if (Phone.prefs(this).contains("token")) { toast("This phone is already in a fleet."); return; }
        if ("join".equals(what)) code.setText(c);
        else if ("move".equals(what)) new AlertDialog.Builder(this).setTitle("Move this phone to the app?")
            .setMessage("It keeps its name and place in the fleet, and the web page on this phone stops checking in.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Move", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { enter(true, c); } }).show();
    }
    private void enter(final boolean move, final String c) {
        if (busy) return;
        final String called = name.getText().toString().trim();
        if (c.trim().isEmpty()) { toast("Type the code first."); return; }
        busy = true; join.setEnabled(false);
        new Thread(new Runnable() { public void run() {
            String bad = null; JSONObject r = null;
            try { r = move ? Api.call("claim", new JSONObject().put("p_code", c)) : Api.call("join", new JSONObject().put("p_code", c).put("p_name", called)); }
            catch (Api.Refused e) { bad = e.getMessage(); } catch (Exception e) { bad = "Cannot reach the server. Check the connection."; }
            if (r != null && r.optString("token").isEmpty()) bad = "That did not work.";
            if (bad == null) Phone.prefs(MainActivity.this).edit().clear().putString("token", r.optString("token"))
                .putString("name", r.optString("name", called)).commit();
            final String say = bad;
            h.post(new Runnable() { public void run() {
                busy = false; join.setEnabled(true);
                if (say != null) { toast(say); return; }
                code.setText(""); power(true);
            } });
        } }).start();
    }
    private void power(boolean on) {
        Phone.prefs(this).edit().putBoolean("on", on).apply();
        if (on) {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[] { "android.permission.POST_NOTIFICATIONS" }, 1);
            MeterService.start(this, null);
        } else { stopService(new Intent(this, MeterService.class)); tell("pause", Phone.prefs(this).getString("token", "")); }
        draw();
    }
    private void tell(final String fn, final String token) {
        new Thread(new Runnable() { public void run() { try { Api.call(fn, new JSONObject().put("p_token", token)); } catch (Exception e) { /* it drops off the meter by itself */ } } }).start();
    }
    private void leave() {
        new AlertDialog.Builder(this).setTitle("Leave the fleet?").setNegativeButton("Cancel", null)
            .setPositiveButton("Leave", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                String t = Phone.prefs(MainActivity.this).getString("token", "");
                stopService(new Intent(MainActivity.this, MeterService.class));
                Phone.prefs(MainActivity.this).edit().clear().commit();
                tell("leave", t); draw();
            } }).show();
    }
    private boolean free() {
        return Build.VERSION.SDK_INT < 23 || ((PowerManager) getSystemService(POWER_SERVICE)).isIgnoringBatteryOptimizations(getPackageName());
    }
    private void askMedia() {
        if (Build.VERSION.SDK_INT >= 23) requestPermissions(new String[] { "android.permission.CAMERA", "android.permission.RECORD_AUDIO" }, 2);
        else toast("Already allowed on this phone.");
    }
    private void background() {
        if (free()) return;
        try { startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))); }
        catch (ActivityNotFoundException e) { toast("This phone has no setting for that."); }
    }
    private void draw() {
        SharedPreferences p = Phone.prefs(this);
        boolean in = p.contains("token");
        joinBox.setVisibility(in ? View.GONE : View.VISIBLE); meterBox.setVisibility(in ? View.VISIBLE : View.GONE);
        if (!in) return;
        title.setText(p.getString("name", "")); status.setText(MeterService.status);
        onoff.setText(MeterService.running ? "Stop" : "Start");
        battery.setText(free() ? "Runs with the screen off" : "Allow running with the screen off"); battery.setEnabled(!free());
        boolean media = Build.VERSION.SDK_INT < 23 || (checkSelfPermission("android.permission.CAMERA") == android.content.pm.PackageManager.PERMISSION_GRANTED
            && checkSelfPermission("android.permission.RECORD_AUDIO") == android.content.pm.PackageManager.PERMISSION_GRANTED);
        perms.setText(media ? "Camera and mic allowed" : "Allow camera and mic"); perms.setEnabled(!media);
        cpu.setText(Phone.speed(p.getLong("cpu", 0))); gpu.setText(Phone.speed(p.getLong("gpu", 0)));
        double hz = Phone.cpuHz(); double[] b = Phone.battery(this);
        info.setText(Phone.model() + "\n" + Phone.cpuName() + ", " + Phone.cores() + " cores"
            + (hz > 0 ? ", " + String.format(java.util.Locale.US, "%.1f", hz / 1e9) + " GHz of cycles" : "")
            + "\n" + p.getString("gpu_name", "") + "\n" + (b[0] < 0 ? "" : "Battery " + Math.round(b[0]) + "%" + (b[2] > 0 ? ", charging" : "") + "\n") + (b[1] < 0 ? "" : "Battery temperature " + Math.round(b[1]) + "\u00b0C"));
    }
}
