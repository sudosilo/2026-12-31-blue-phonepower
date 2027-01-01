package app.phonepower;

import java.io.*;
import java.net.*;
import org.json.JSONObject;

final class Api {
    static final String URL = "https://vogxdikogfaxhwcgajfg.supabase.co/rest/v1/rpc/phonepower_";
    static final String KEY = "sb_publishable_b9N7M8W5NpGgsus1ZUQgaw_3QQBxFm1";

    static final class Refused extends IOException {
        final int status;
        Refused(int status, String msg) { super(msg); this.status = status; }
    }

    static JSONObject call(String fn, JSONObject body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(URL + fn).openConnection();
        try {
            c.setConnectTimeout(15000); c.setReadTimeout(15000);
            c.setRequestMethod("POST"); c.setDoOutput(true);
            c.setRequestProperty("apikey", KEY);
            c.setRequestProperty("Content-Type", "application/json");
            OutputStream o = c.getOutputStream();
            o.write(body.toString().getBytes("UTF-8")); o.close();
            int s = c.getResponseCode();
            InputStream in = s < 400 ? c.getInputStream() : c.getErrorStream();
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            if (in != null) { byte[] q = new byte[4096]; int n; while ((n = in.read(q)) > 0 && b.size() < 65536) b.write(q, 0, n); }
            JSONObject r;
            try { r = new JSONObject(b.toString("UTF-8")); } catch (org.json.JSONException e) { r = new JSONObject(); }
            if (s >= 400) throw new Refused(s, r.optString("message", "The server said no."));
            return r;
        } finally { c.disconnect(); }
    }
}
