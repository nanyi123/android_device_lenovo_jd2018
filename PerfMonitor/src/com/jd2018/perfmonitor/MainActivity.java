package com.jd2018.perfmonitor;

import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;
import android.window.TaskFpsCallback;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.slider.Slider;

import java.util.Locale;

public class MainActivity extends AppCompatActivity
        implements SharedPreferences.OnSharedPreferenceChangeListener {

    private SharedPreferences prefs;
    private Handler handler;
    private WindowManager wm;

    private MaterialSwitch switchMaster;
    private TextView tvMasterDesc;
    private TextView tvTopApp;
    private TextView tvFpsValue;
    private TextView tvCpuLittle;
    private TextView tvCpuBig;
    private TextView tvCpuCores;
    private LinearProgressIndicator progCpuLittle;
    private LinearProgressIndicator progCpuBig;
    private TextView tvGpuFreq;
    private TextView tvGpuBusy;
    private LinearProgressIndicator progGpu;
    private TextView tvDdrBw;
    private LinearProgressIndicator progDdrBw;
    private TextView tvGpuBw;
    private TextView tvRamUsage;

    private int registeredTaskId = -1;
    private volatile float latestFps = -1f;
    private boolean updatingSwitchFromPrefs = false;

    private final TaskFpsCallback fpsCallback = new TaskFpsCallback() {
        @Override
        public void onFpsReported(float fps) {
            latestFps = fps;
        }
    };

    private final Runnable uiRefreshRunnable = new Runnable() {
        @Override
        public void run() {
            refreshDashboard();
            int interval = prefs.getInt(Prefs.KEY_INTERVAL, 1000);
            handler.postDelayed(this, interval);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        DynamicColors.applyToActivityIfAvailable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = Prefs.get(this);
        handler = new Handler(Looper.getMainLooper());
        wm = getSystemService(WindowManager.class);

        bindViews();
        initSettingsControls();
    }

    private void bindViews() {
        switchMaster = findViewById(R.id.switch_master);
        tvMasterDesc = findViewById(R.id.tv_master_desc);
        tvTopApp = findViewById(R.id.tv_top_app);
        tvFpsValue = findViewById(R.id.tv_fps_value);
        tvCpuLittle = findViewById(R.id.tv_cpu_little);
        tvCpuBig = findViewById(R.id.tv_cpu_big);
        tvCpuCores = findViewById(R.id.tv_cpu_cores);
        progCpuLittle = findViewById(R.id.prog_cpu_little);
        progCpuBig = findViewById(R.id.prog_cpu_big);
        tvGpuFreq = findViewById(R.id.tv_gpu_freq);
        tvGpuBusy = findViewById(R.id.tv_gpu_busy);
        progGpu = findViewById(R.id.prog_gpu);
        tvDdrBw = findViewById(R.id.tv_ddr_bw);
        progDdrBw = findViewById(R.id.prog_ddr_bw);
        tvGpuBw = findViewById(R.id.tv_gpu_bw);
        tvRamUsage = findViewById(R.id.tv_ram_usage);
    }

    private void initSettingsControls() {
        syncMasterSwitch();
        switchMaster.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (updatingSwitchFromPrefs) return;
            if (isChecked) {
                if (!Settings.canDrawOverlays(this)) {
                    updatingSwitchFromPrefs = true;
                    switchMaster.setChecked(false);
                    updatingSwitchFromPrefs = false;
                    Toast.makeText(this, R.string.overlay_permission_needed, Toast.LENGTH_SHORT).show();
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                    return;
                }
                prefs.edit().putBoolean(Prefs.KEY_ENABLED, true).apply();
                startForegroundService(new Intent(this, PerfMonitorService.class));
            } else {
                prefs.edit().putBoolean(Prefs.KEY_ENABLED, false).apply();
                stopService(new Intent(this, PerfMonitorService.class));
            }
            updateMasterDesc(isChecked);
        });

        ChipGroup intervalGroup = findViewById(R.id.chip_group_interval);
        int curInterval = prefs.getInt(Prefs.KEY_INTERVAL, 1000);
        if (curInterval == 500) intervalGroup.check(R.id.chip_500);
        else if (curInterval == 2000) intervalGroup.check(R.id.chip_2000);
        else intervalGroup.check(R.id.chip_1000);

        intervalGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            int id = checkedIds.get(0);
            int val = 1000;
            if (id == R.id.chip_500) val = 500;
            else if (id == R.id.chip_2000) val = 2000;
            prefs.edit().putInt(Prefs.KEY_INTERVAL, val).apply();
        });

        Slider alphaSlider = findViewById(R.id.slider_alpha);
        alphaSlider.setValue(prefs.getInt(Prefs.KEY_ALPHA, 85));
        alphaSlider.addOnChangeListener((slider, value, fromUser) -> {
            if (fromUser) prefs.edit().putInt(Prefs.KEY_ALPHA, (int) value).apply();
        });

        bindFilterChip(R.id.chip_show_fps, Prefs.KEY_SHOW_FPS);
        bindFilterChip(R.id.chip_show_cpu, Prefs.KEY_SHOW_CPU);
        bindFilterChip(R.id.chip_show_gpu, Prefs.KEY_SHOW_GPU);
        bindFilterChip(R.id.chip_show_mem, Prefs.KEY_SHOW_MEM);
    }

    private void bindFilterChip(int chipId, String key) {
        Chip chip = findViewById(chipId);
        chip.setChecked(prefs.getBoolean(key, true));
        chip.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(key, isChecked).apply());
    }

    private void syncMasterSwitch() {
        boolean enabled = prefs.getBoolean(Prefs.KEY_ENABLED, false);
        updatingSwitchFromPrefs = true;
        switchMaster.setChecked(enabled);
        updatingSwitchFromPrefs = false;
        updateMasterDesc(enabled);
    }

    private void updateMasterDesc(boolean enabled) {
        tvMasterDesc.setText(enabled ? R.string.monitor_master_desc_on : R.string.monitor_master_desc_off);
    }

    @Override
    protected void onStart() {
        super.onStart();
        prefs.registerOnSharedPreferenceChangeListener(this);
        syncMasterSwitch();
        handler.post(uiRefreshRunnable);
    }

    @Override
    protected void onStop() {
        handler.removeCallbacks(uiRefreshRunnable);
        unregisterFps();
        prefs.unregisterOnSharedPreferenceChangeListener(this);
        super.onStop();
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
        if (Prefs.KEY_ENABLED.equals(key)) {
            runOnUiThread(this::syncMasterSwitch);
        }
    }

    private void refreshDashboard() {
        PerfReader.Snapshot s = PerfReader.read();
        tvTopApp.setText(s.topAppName);

        if (s.topTaskId != -1 && s.topTaskId != registeredTaskId) {
            unregisterFps();
            try {
                wm.registerTaskFpsCallback(s.topTaskId, Runnable::run, fpsCallback);
                registeredTaskId = s.topTaskId;
                latestFps = -1f;
            } catch (Throwable ignored) {
            }
        }
        tvFpsValue.setText(latestFps >= 0f
                ? String.format(Locale.US, "%d FPS", Math.round(latestFps))
                : "-- FPS");

        tvCpuLittle.setText(String.format(Locale.US, "%d / %d MHz", s.littleCurMhz, s.littleMaxMhz));
        tvCpuBig.setText(String.format(Locale.US, "%d / %d MHz", s.bigCurMhz, s.bigMaxMhz));
        progCpuLittle.setProgress(s.littleMaxMhz > 0 ? Math.min(100, s.littleCurMhz * 100 / s.littleMaxMhz) : 0);
        progCpuBig.setProgress(s.bigMaxMhz > 0 ? Math.min(100, s.bigCurMhz * 100 / s.bigMaxMhz) : 0);

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            if (i > 0) sb.append(i == 4 ? "\n" : "  ");
            sb.append(i).append(':').append(s.cpuMhz[i]);
        }
        tvCpuCores.setText(sb.toString());

        tvGpuFreq.setText(String.format(Locale.US, "%d / %d MHz", s.gpuCurMhz, s.gpuMaxMhz));
        tvGpuBusy.setText(String.format(Locale.US, "%d%%", s.gpuBusyPct));
        progGpu.setProgress(s.gpuBusyPct);

        tvDdrBw.setText(String.format(Locale.US, "%d / %d MB/s", s.ddrBwMb, s.ddrBwMaxMb));
        progDdrBw.setProgress(s.ddrBwMaxMb > 0 ? Math.min(100, s.ddrBwMb * 100 / s.ddrBwMaxMb) : 0);
        tvGpuBw.setText(String.format(Locale.US, "%d MB/s", s.gpuBwMb));
        tvRamUsage.setText(String.format(Locale.US, "%.2f / %.2f GB",
                s.ramUsedMb / 1024f, s.ramTotalMb / 1024f));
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
}
