package com.jd2018.perfmonitor;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.window.TaskFpsCallback;

import java.util.Locale;

public class PerfMonitorService extends Service
        implements SharedPreferences.OnSharedPreferenceChangeListener {

    public static final String ACTION_STOP = "com.jd2018.perfmonitor.ACTION_STOP";
    private static final String CHANNEL_ID = "perf_monitor_channel";
    private static final int NOTIF_ID = 1001;

    private WindowManager wm;
    private Handler handler;
    private SharedPreferences prefs;

    private View overlayView;
    private WindowManager.LayoutParams layoutParams;
    private LinearLayout detailsContainer;
    private TextView tvFps;
    private TextView tvCpu;
    private TextView tvGpu;
    private TextView tvMem;
    private TextView btnCollapse;

    private int registeredTaskId = -1;
    private volatile float latestFps = -1f;
    private int intervalMs = 1000;
    private boolean showFps = true;
    private boolean showCpu = true;
    private boolean showGpu = true;
    private boolean showMem = true;
    private boolean collapsed = false;

    private final TaskFpsCallback fpsCallback = new TaskFpsCallback() {
        @Override
        public void onFpsReported(float fps) {
            latestFps = fps;
        }
    };

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            updateOverlay();
            handler.postDelayed(this, intervalMs);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        wm = getSystemService(WindowManager.class);
        handler = new Handler(Looper.getMainLooper());
        prefs = Prefs.get(this);
        prefs.registerOnSharedPreferenceChangeListener(this);
        loadSettings();
        createNotificationChannel();
        startForeground(NOTIF_ID, buildNotification());
        addOverlay();
        handler.post(tickRunnable);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopMonitoringAndSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(tickRunnable);
        unregisterFps();
        if (overlayView != null) {
            try {
                wm.removeViewImmediate(overlayView);
            } catch (Throwable ignored) {
            }
            overlayView = null;
        }
        prefs.unregisterOnSharedPreferenceChangeListener(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
        if (Prefs.KEY_ENABLED.equals(key) && !sharedPreferences.getBoolean(Prefs.KEY_ENABLED, false)) {
            stopSelf();
            return;
        }
        loadSettings();
        applyOverlayVisibilityAndAlpha();
    }

    private void loadSettings() {
        intervalMs = prefs.getInt(Prefs.KEY_INTERVAL, 1000);
        showFps = prefs.getBoolean(Prefs.KEY_SHOW_FPS, true);
        showCpu = prefs.getBoolean(Prefs.KEY_SHOW_CPU, true);
        showGpu = prefs.getBoolean(Prefs.KEY_SHOW_GPU, true);
        showMem = prefs.getBoolean(Prefs.KEY_SHOW_MEM, true);
        collapsed = prefs.getBoolean(Prefs.KEY_COLLAPSED, false);
    }

    private void addOverlay() {
        overlayView = LayoutInflater.from(this).inflate(R.layout.overlay_panel, null);
        detailsContainer = overlayView.findViewById(R.id.ov_details);
        tvFps = overlayView.findViewById(R.id.ov_fps);
        tvCpu = overlayView.findViewById(R.id.ov_cpu);
        tvGpu = overlayView.findViewById(R.id.ov_gpu);
        tvMem = overlayView.findViewById(R.id.ov_mem);
        btnCollapse = overlayView.findViewById(R.id.ov_btn_collapse);
        TextView btnClose = overlayView.findViewById(R.id.ov_btn_close);

        layoutParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        layoutParams.gravity = Gravity.TOP | Gravity.START;
        layoutParams.x = prefs.getInt(Prefs.KEY_OV_X, 24);
        layoutParams.y = prefs.getInt(Prefs.KEY_OV_Y, 120);

        btnClose.setOnClickListener(v -> stopMonitoringAndSelf());
        btnCollapse.setOnClickListener(v -> {
            collapsed = !collapsed;
            prefs.edit().putBoolean(Prefs.KEY_COLLAPSED, collapsed).apply();
            applyOverlayVisibilityAndAlpha();
        });

        overlayView.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;
            private float touchX, touchY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = layoutParams.x;
                        startY = layoutParams.y;
                        touchX = event.getRawX();
                        touchY = event.getRawY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (event.getRawX() - touchX);
                        int dy = (int) (event.getRawY() - touchY);
                        if (Math.abs(dx) > 4 || Math.abs(dy) > 4) moved = true;
                        layoutParams.x = startX + dx;
                        layoutParams.y = startY + dy;
                        try {
                            wm.updateViewLayout(overlayView, layoutParams);
                        } catch (Throwable ignored) {
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (moved) {
                            prefs.edit()
                                    .putInt(Prefs.KEY_OV_X, layoutParams.x)
                                    .putInt(Prefs.KEY_OV_Y, layoutParams.y)
                                    .apply();
                        }
                        return true;
                }
                return false;
            }
        });

        applyOverlayVisibilityAndAlpha();
        wm.addView(overlayView, layoutParams);
    }

    private void applyOverlayVisibilityAndAlpha() {
        if (overlayView == null) return;
        float alpha = prefs.getInt(Prefs.KEY_ALPHA, 85) / 100f;
        overlayView.setAlpha(alpha);
        tvFps.setVisibility(showFps ? View.VISIBLE : View.INVISIBLE);
        tvCpu.setVisibility(showCpu ? View.VISIBLE : View.GONE);
        tvGpu.setVisibility(showGpu ? View.VISIBLE : View.GONE);
        tvMem.setVisibility(showMem ? View.VISIBLE : View.GONE);
        detailsContainer.setVisibility(collapsed ? View.GONE : View.VISIBLE);
        btnCollapse.setText(collapsed ? "▸" : "▾");
    }

    private void updateOverlay() {
        PerfReader.Snapshot s = PerfReader.read();
        if (showFps) {
            if (s.topTaskId != -1 && s.topTaskId != registeredTaskId) {
                unregisterFps();
                try {
                    wm.registerTaskFpsCallback(s.topTaskId, Runnable::run, fpsCallback);
                    registeredTaskId = s.topTaskId;
                    latestFps = -1f;
                } catch (Throwable ignored) {
                }
            }
            if (latestFps >= 0f) {
                tvFps.setText(String.format(Locale.US, "%d FPS", Math.round(latestFps)));
            } else {
                tvFps.setText("-- FPS");
            }
        } else {
            unregisterFps();
        }

        if (!collapsed) {
            if (showCpu) {
                tvCpu.setText(String.format(Locale.US, "CPU L %d · B %d MHz",
                        s.littleCurMhz, s.bigCurMhz));
            }
            if (showGpu) {
                tvGpu.setText(String.format(Locale.US, "GPU %d MHz · %d%%",
                        s.gpuCurMhz, s.gpuBusyPct));
            }
            if (showMem) {
                tvMem.setText(String.format(Locale.US, "BW %d MB/s · GPU %d",
                        s.ddrBwMb, s.gpuBwMb));
            }
        }
    }

    private void unregisterFps() {
        if (registeredTaskId != -1) {
            try {
                wm.unregisterTaskFpsCallback(fpsCallback);
            } catch (Throwable ignored) {
            }
            registeredTaskId = -1;
            latestFps = -1f;
        }
    }

    private void stopMonitoringAndSelf() {
        prefs.edit().putBoolean(Prefs.KEY_ENABLED, false).apply();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void createNotificationChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, PerfMonitorService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE);

        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_monitor)
                .setContentTitle(getString(R.string.notif_title))
                .setContentText(getString(R.string.notif_text))
                .setContentIntent(openPi)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(
                        null, getString(R.string.action_stop), stopPi).build())
                .build();
    }
}
