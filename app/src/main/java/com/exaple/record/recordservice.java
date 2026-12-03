package com.example.pubgclipper;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.Notification.Builder;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class RecordService extends Service {

    public static final String ACTION_START = "START";
    public static final String ACTION_STOP = "STOP";
    private static final String CHANNEL_ID = "pubg_clipper";
    private static final int NOTIF_ID = 1;

    private WindowManager wm;
    private MediaProjection projection;
    private MediaRecorder recorder;
    private VirtualDisplay virtualDisplay;
    private TextView bubble;
    private File sessionDir;
    private long startTime;
    private final List<Long> kills = new ArrayList<>();
    private boolean stopping = false;
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_START.equals(intent.getAction())) {
            startRecording(intent);
        } else if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopAndProcess();
        }
        return START_NOT_STICKY;
    }

    private void startRecording(Intent intent) {
        Notification notif = buildNotification("جاري التسجيل... دوس الفقاعة عند كل كيل");
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIF_ID, notif);
        }

        int resultCode = intent.getIntExtra("resultCode", Activity.RESULT_CANCELED);
        Intent data;
        if (Build.VERSION.SDK_INT >= 33) {
            data = intent.getParcelableExtra("data", Intent.class);
        } else {
            data = intent.getParcelableExtra("data");
        }

        MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        projection = mpm.getMediaProjection(resultCode, data);
        projection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                stopAndProcess();
            }
        }, null);

        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        File root = getExternalFilesDir(Environment.DIRECTORY_MOVIES);
        sessionDir = new File(root, "PUBG_" + stamp);
        sessionDir.mkdirs();

        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int w = Math.max(dm.widthPixels, dm.heightPixels);
        int h = Math.min(dm.widthPixels, dm.heightPixels);

        recorder = new MediaRecorder();
        recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
        recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        recorder.setOutputFile(new File(sessionDir, "game.mp4").getAbsolutePath());
        recorder.setVideoSize(w, h);
        recorder.setVideoFrameRate(60);
        recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
        recorder.setVideoEncodingBitRate(8_000_000);
        try {
            recorder.prepare();
        } catch (IOException e) {
            e.printStackTrace();
            stopSelf();
            return;
        }

        virtualDisplay = projection.createVirtualDisplay(
                "PUBGClipper", w, h, dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                recorder.getSurface(), null, null);

        recorder.start();
        startTime = SystemClock.elapsedRealtime();

        showBubble();
    }

    private void showBubble() {
        int size = dp(56);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                size, size,
                Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 20;
        params.y = dp(80);

        bubble = new TextView(this);
        bubble.setText("0");
        bubble.setGravity(Gravity.CENTER);
        bubble.setTextColor(Color.WHITE);
        bubble.setTextSize(14f);
        bubble.setTypeface(Typeface.DEFAULT_BOLD);

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.argb(190, 229, 57, 53));
        bubble.setBackground(bg);

        final float[] down = new float[2];
        final int[] base = new int[2];
        final boolean[] dragging = {false};

        bubble.setOnTouchListener((v, e) -> {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = e.getRawX();
                    down[1] = e.getRawY();
                    base[0] = params.x;
                    base[1] = params.y;
                    dragging[0] = false;
                    break;

                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - down[0];
                    float dy = e.getRawY() - down[1];
                    if (Math.abs(dx) > 15 || Math.abs(dy) > 15) dragging[0] = true;
                    if (dragging[0]) {
                        params.x = base[0] + (int) dx;
                        params.y = base[1] + (int) dy;
                        wm.updateViewLayout(bubble, params);
                    }
                    break;

                case MotionEvent.ACTION_UP:
                    if (!dragging[0]) {
                        addKill();
                    }
                    break;
            }
            return true;
        });

        wm.addView(bubble, params);
    }

    private void addKill() {
        kills.add(SystemClock.elapsedRealtime() - startTime);
        bubble.setText(String.valueOf(kills.size()));
    }

    private void stopAndProcess() {
        if (stopping) return;
        stopping = true;

        try {
            if (recorder != null) recorder.stop();
        } catch (RuntimeException ignored) {
        }
        if (recorder != null) {
            recorder.release();
            recorder = null;
        }
        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }
        if (projection != null) {
            projection.stop();
            projection = null;
        }
        if (bubble != null) {
            wm.removeView(bubble);
            bubble = null;
        }

        saveKillsFile();

        Toast.makeText(this,
                "تم حفظ " + kills.size() + " كيل. المسار: " + sessionDir.getAbsolutePath(),
                Toast.LENGTH_LONG).show();

        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    // بيكتب ملف فيه وقت كل كيل بالثانية والدقيقة، عشان تعرف توقيتهم في الفيديو
    private void saveKillsFile() {
        File file = new File(sessionDir, "kills.txt");
        try (FileWriter fw = new FileWriter(file)) {
            for (int i = 0; i < kills.size(); i++) {
                long sec = kills.get(i) / 1000;
                fw.write("كيل " + (i + 1) + ": "
                        + String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60)
                        + " (" + sec + " ثانية)\n");
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private Notification buildNotification(String text) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "PUBG Clipper", NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }

        PendingIntent stopIntent = PendingIntent.getService(
                this, 0,
                new Intent(this, RecordService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("PUBG Clipper")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setOngoing(true)
                .addAction(0, "إنهاء التصوير", stopIntent)
                .build();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }
}