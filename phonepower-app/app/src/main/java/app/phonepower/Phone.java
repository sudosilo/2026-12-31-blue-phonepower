package app.phonepower;

import android.content.*;
import android.os.*;
import java.io.*;
import java.util.Locale;

/** What this phone is, and its saved place in the fleet. */
final class Phone {
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("phonepower", Context.MODE_PRIVATE); }

    static String read(String path) {
        try (BufferedReader r = new BufferedReader(new FileReader(path))) { String s = r.readLine(); return s == null ? "" : s.trim(); }
        catch (IOException | RuntimeException e) { return ""; }
    }
    private static double number(String s) { try { return Double.parseDouble(s); } catch (NumberFormatException e) { return 0; } }

    static int cores() {
        int n = Runtime.getRuntime().availableProcessors();
        String[] l = new File("/sys/devices/system/cpu").list(new FilenameFilter() {
            public boolean accept(File d, String f) { return f.matches("cpu[0-9]+"); } });
        return Math.max(1, Math.min(64, l == null ? n : Math.max(n, l.length)));
    }
    /** Top clock of every core added together, in cycles per second. Zero when the phone hides it. */
    static double cpuHz() {
        double sum = 0;
        for (int i = 0, n = cores(); i < n; i++) {
            double k = number(read("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq"));
            if (k <= 0) return 0;
            sum += k * 1000;
        }
        return sum;
    }
    /** Only some graphics chips show their clock. */
    static double gpuHz() { return number(read("/sys/class/kgsl/kgsl-3d0/max_gpuclk")); }

    static String cpuName() {
        if (Build.VERSION.SDK_INT >= 31 && !Build.UNKNOWN.equals(Build.SOC_MODEL)) return Build.SOC_MANUFACTURER + " " + Build.SOC_MODEL;
        return Build.HARDWARE;
    }
    static String model() { return Build.MANUFACTURER + " " + Build.MODEL; }

    /** Battery level, temperature in Celsius, and whether it is on power. */
    static double[] battery(Context c) {
        Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null) return new double[] { -1, -1, 0 };
        int l = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), m = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int t = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
        return new double[] { l < 0 || m <= 0 ? -1 : l * 100.0 / m, t <= 0 ? -1 : t / 10.0, b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0 ? 1 : 0 };
    }

    /** Energy left in the battery, in watt hours. Zero when the phone does not say. */
    static double wattHours(Context c) {
        Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        BatteryManager m = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
        if (b == null || m == null) return 0;
        double volts = b.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0); if (volts > 100) volts /= 1000;
        double wh = m.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) / 1e6 * volts;
        return wh > 0.01 && wh < 200 ? wh : 0;
    }

    static String speed(double n) {
        if (n <= 0) return "not tested";
        String[] u = { "H/s", "kH/s", "MH/s", "GH/s" }; int i = 0;
        while (n >= 1000 && i < 3) { n /= 1000; i++; }
        return String.format(Locale.US, n >= 100 || i == 0 ? "%.0f %s" : n >= 10 ? "%.1f %s" : "%.2f %s", n, u[i]);
    }
}
