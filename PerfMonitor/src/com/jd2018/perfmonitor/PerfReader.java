package com.jd2018.perfmonitor;

import android.app.ActivityTaskManager;
import android.app.ActivityTaskManager.RootTaskInfo;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;

public final class PerfReader {

    public static final class Snapshot {
        public final int[] cpuMhz = new int[8];
        public int littleMaxMhz = 1843;
        public int bigMaxMhz = 2150;
        public int littleCurMhz;
        public int bigCurMhz;

        public int gpuCurMhz;
        public int gpuMaxMhz = 430;
        public int gpuBusyPct;

        public int ddrBwMb;
        public int ddrBwMaxMb = 6881;
        public int gpuBwMb;

        public int ramUsedMb;
        public int ramTotalMb;

        public int topTaskId = -1;
        public String topAppName = "—";
    }

    private PerfReader() {}

    public static Snapshot read() {
        Snapshot s = new Snapshot();

        int maxLittle = 0;
        int maxBig = 0;
        for (int i = 0; i < 8; i++) {
            int mhz = readInt("/sys/devices/system/cpu/cpu" + i + "/cpufreq/scaling_cur_freq", 0) / 1000;
            s.cpuMhz[i] = mhz;
            if (i < 4) {
                if (mhz > maxLittle) maxLittle = mhz;
            } else {
                if (mhz > maxBig) maxBig = mhz;
            }
        }
        s.littleCurMhz = maxLittle;
        s.bigCurMhz = maxBig;
        int lMax = readInt("/sys/devices/system/cpu/cpu0/cpufreq/scaling_max_freq", 0) / 1000;
        int bMax = readInt("/sys/devices/system/cpu/cpu4/cpufreq/scaling_max_freq", 0) / 1000;
        if (lMax > 0) s.littleMaxMhz = lMax;
        if (bMax > 0) s.bigMaxMhz = bMax;

        int gpuHz = readInt("/sys/class/kgsl/kgsl-3d0/gpuclk", -1);
        if (gpuHz < 0) {
            gpuHz = readInt("/sys/class/devfreq/5000000.qcom,kgsl-3d0/cur_freq", 0);
        }
        s.gpuCurMhz = gpuHz / 1_000_000;

        int gpuMaxHz = readInt("/sys/class/kgsl/kgsl-3d0/max_gpuclk", -1);
        if (gpuMaxHz < 0) {
            gpuMaxHz = readInt("/sys/class/devfreq/5000000.qcom,kgsl-3d0/max_freq", 430_000_000);
        }
        if (gpuMaxHz > 0) s.gpuMaxMhz = gpuMaxHz / 1_000_000;

        s.gpuBusyPct = readPercent("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage");

        s.ddrBwMb = readInt("/sys/class/devfreq/soc:qcom,cpu-cpu-ddr-bw/cur_freq", 0);
        int ddrMax = readInt("/sys/class/devfreq/soc:qcom,cpu-cpu-ddr-bw/max_freq", 6881);
        if (ddrMax > 0) s.ddrBwMaxMb = ddrMax;
        s.gpuBwMb = readInt("/sys/class/devfreq/soc:qcom,gpubw/cur_freq", 0);

        readMemInfo(s);
        readTopTask(s);
        return s;
    }

    private static void readTopTask(Snapshot s) {
        try {
            RootTaskInfo info = ActivityTaskManager.getService().getFocusedRootTaskInfo();
            if (info != null) {
                s.topTaskId = info.taskId;
                if (info.topActivity != null) {
                    s.topAppName = info.topActivity.getPackageName();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void readMemInfo(Snapshot s) {
        long totalKb = 0;
        long availKb = 0;
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/meminfo"), 1024)) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("MemTotal:")) {
                    totalKb = parseMemKb(line);
                } else if (line.startsWith("MemAvailable:")) {
                    availKb = parseMemKb(line);
                    break;
                }
            }
        } catch (IOException ignored) {
        }
        s.ramTotalMb = (int) (totalKb / 1024);
        s.ramUsedMb = (int) (Math.max(0, totalKb - availKb) / 1024);
    }

    private static long parseMemKb(String line) {
        int i = 0;
        int n = line.length();
        while (i < n && !Character.isDigit(line.charAt(i))) i++;
        int start = i;
        while (i < n && Character.isDigit(line.charAt(i))) i++;
        if (start >= i) return 0;
        try {
            return Long.parseLong(line.substring(start, i));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static int readPercent(String path) {
        String raw = readString(path);
        if (raw == null) return 0;
        int end = 0;
        while (end < raw.length() && Character.isDigit(raw.charAt(end))) end++;
        if (end == 0) return 0;
        try {
            return Integer.parseInt(raw.substring(0, end));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static int readInt(String path, int fallback) {
        String raw = readString(path);
        if (raw == null || raw.isEmpty()) return fallback;
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String readString(String path) {
        try (BufferedReader br = new BufferedReader(new FileReader(path), 64)) {
            String line = br.readLine();
            return line != null ? line.trim() : null;
        } catch (IOException e) {
            return null;
        }
    }
}
