package com.jd2018.perfmonitor;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {
    public static final String PREF_NAME = "perf_monitor_prefs";
    public static final String KEY_ENABLED = "monitoring_enabled";
    public static final String KEY_INTERVAL = "interval_ms";
    public static final String KEY_ALPHA = "overlay_alpha";
    public static final String KEY_SHOW_FPS = "show_fps";
    public static final String KEY_SHOW_CPU = "show_cpu";
    public static final String KEY_SHOW_GPU = "show_gpu";
    public static final String KEY_SHOW_MEM = "show_mem";
    public static final String KEY_OV_X = "overlay_x";
    public static final String KEY_OV_Y = "overlay_y";
    public static final String KEY_COLLAPSED = "overlay_collapsed";

    private Prefs() {}

    public static SharedPreferences get(Context context) {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }
}
