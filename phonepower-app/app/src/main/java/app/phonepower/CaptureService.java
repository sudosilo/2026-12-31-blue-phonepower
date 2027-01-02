package app.phonepower;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.ImageFormat;
import android.hardware.camera2.*;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.media.*;
import android.os.*;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.Executors;

/** Records audio or takes a photo on command, then stops. Runs as a camera/microphone foreground service
 *  so Android shows the green dot while it works. Files are saved in the app's own Movies folder on the phone. */
public class CaptureService extends Service {
    private static MediaRecorder rec;
    private static CaptureService liveRec;
    private HandlerThread camThread;

    static void start(Context c, String job, String param) {
        Intent i = new Intent(c, CaptureService.class).setAction(job).putExtra("param", param == null ? "" : param);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }
    static void stopRecording(Context c) { if (liveRec != null) liveRec.finishRec(); }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        int type = 0;
        if (Build.VERSION.SDK_INT >= 30) type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        if (Build.VERSION.SDK_INT >= 29) startForeground(2, note(), type); else startForeground(2, note());
        String job = i == null ? "" : i.getAction(), param = i == null ? "" : i.getStringExtra("param");
        if ("rec".equals(job)) startRec(param); else if ("photo".equals(job)) photo(param);
        else stopSelf();
        return START_NOT_STICKY;
    }

    private Notification note() {
        NotificationManager m = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            m.createNotificationChannel(new NotificationChannel("capture", "Phone Power camera and mic", NotificationManager.IMPORTANCE_LOW));
            b = new Notification.Builder(this, "capture");
        } else b = new Notification.Builder(this);
        return b.setSmallIcon(R.drawable.ic_note).setColor(0xFF1660D8).setContentTitle("Phone Power")
            .setContentText("Using the camera or microphone").setOngoing(true).build();
    }
    private File out(String ext) {
        File dir = getExternalFilesDir(Environment.DIRECTORY_MOVIES);
        if (dir != null) dir.mkdirs();
        return new File(dir, "phonepower-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + "." + ext);
    }

    private void startRec(String param) {
        if (rec != null) { stopSelf(); return; }
        int secs = 60; try { secs = Math.max(5, Math.min(600, Integer.parseInt(param.trim()))); } catch (Exception e) {}
        try {
            MediaRecorder r = Build.VERSION.SDK_INT >= 31 ? new MediaRecorder(this) : new MediaRecorder();
            r.setAudioSource(MediaRecorder.AudioSource.MIC);
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            r.setOutputFile(out("m4a").getAbsolutePath());
            r.setMaxDuration(secs * 1000);
            r.setOnInfoListener((mr, what, extra) -> { if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) finishRec(); });
            r.prepare(); r.start();
            rec = r; liveRec = this;
        } catch (Exception e) { rec = null; stopSelf(); }
    }
    private void finishRec() {
        MediaRecorder r = rec; rec = null; liveRec = null;
        if (r != null) try { r.stop(); } catch (Exception e) {} finally { r.release(); }
        stopSelf();
    }

    private void photo(String facing) {
        final CameraManager m = (CameraManager) getSystemService(CAMERA_SERVICE);
        camThread = new HandlerThread("phonepower-cam"); camThread.start();
        final Handler h = new Handler(camThread.getLooper());
        try {
            String pick = null;
            for (String id : m.getCameraIdList()) {
                Integer f = m.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                boolean front = f != null && f == CameraCharacteristics.LENS_FACING_FRONT;
                if (("front".equals(facing)) == front) { pick = id; break; }
                if (pick == null) pick = id;
            }
            if (pick == null) { done(); return; }
            final ImageReader reader = ImageReader.newInstance(1280, 960, ImageFormat.JPEG, 1);
            reader.setOnImageAvailableListener(r -> {
                try (android.media.Image img = r.acquireLatestImage()) {
                    java.nio.ByteBuffer buf = img.getPlanes()[0].getBuffer();
                    byte[] data = new byte[buf.remaining()]; buf.get(data);
                    java.io.FileOutputStream fos = new java.io.FileOutputStream(out("jpg")); fos.write(data); fos.close();
                } catch (Exception e) {} finally { done(); }
            }, h);
            m.openCamera(pick, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice cam) { shoot(cam, reader, h); }
                @Override public void onDisconnected(CameraDevice cam) { cam.close(); done(); }
                @Override public void onError(CameraDevice cam, int e) { cam.close(); done(); }
            }, h);
        } catch (Exception e) { done(); }
    }
    private void shoot(CameraDevice cam, ImageReader reader, Handler h) {
        try {
            final CaptureRequest.Builder req = cam.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            req.addTarget(reader.getSurface());
            req.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO);
            CameraCaptureSession.StateCallback cb = new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession s) {
                    try { s.capture(req.build(), null, h); } catch (Exception e) { cam.close(); done(); }
                }
                @Override public void onConfigureFailed(CameraCaptureSession s) { cam.close(); done(); }
            };
            if (Build.VERSION.SDK_INT >= 28) {
                cam.createCaptureSession(new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                    Collections.singletonList(new OutputConfiguration(reader.getSurface())),
                    Executors.newSingleThreadExecutor(), cb));
            } else {
                cam.createCaptureSession(Collections.singletonList(reader.getSurface()), cb, h);
            }
        } catch (Exception e) { cam.close(); done(); }
    }
    private void done() { try { stopSelf(); } catch (Exception e) {} }

    @Override public void onDestroy() {
        if (rec != null) finishRec();
        if (camThread != null) camThread.quitSafely();
        super.onDestroy();
    }
}
