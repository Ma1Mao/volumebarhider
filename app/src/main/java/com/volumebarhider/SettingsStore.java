package com.volumebarhider;

import android.content.Context;
import android.provider.Settings;
import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;

/**
 * Reads and writes the module configuration.
 *
 * <p>The module app normally writes Settings.System directly after the user grants the
 * "Modify system settings" special access. If that permission is missing, it falls back to
 * a root shell, which is also used by the "restart SystemUI" button.</p>
 */
final class SettingsStore {

    private static final String TAG = "VolumeBarHider";
    private static final long ROOT_TIMEOUT_MS = 30_000L;
    private static final String[] SU_BINARIES = {
            "su",
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/debug_ramdisk/su"
    };

    private SettingsStore() {
    }

    static boolean isGloballyEnabled(Context context) {
        try {
            return Settings.Global.getInt(
                    context.getContentResolver(),
                    ModuleConfig.KEY_GLOBAL_ENABLED, 1) != 0;
        } catch (Throwable t) {
            return true;
        }
    }

    static boolean isOnlyTarget(Context context) {
        return getInt(context, ModuleConfig.KEY_ONLY_TARGET, 0) != 0;
    }

    static String getTargetPackage(Context context) {
        String value = getString(context, ModuleConfig.KEY_TARGET_PACKAGE);
        return value == null ? "" : value.trim();
    }

    static boolean setOnlyTarget(Context context, boolean onlyTarget) {
        return putInt(context, ModuleConfig.KEY_ONLY_TARGET, onlyTarget ? 1 : 0);
    }

    static boolean setTargetPackage(Context context, String packageName) {
        return putString(context, ModuleConfig.KEY_TARGET_PACKAGE, packageName);
    }

    static int getInt(Context context, String key, int defaultValue) {
        try {
            return Settings.System.getInt(context.getContentResolver(), key, defaultValue);
        } catch (Throwable t) {
            return defaultValue;
        }
    }

    static String getString(Context context, String key) {
        try {
            return Settings.System.getString(context.getContentResolver(), key);
        } catch (Throwable t) {
            return null;
        }
    }

    static boolean putInt(Context context, String key, int value) {
        return putString(context, key, String.valueOf(value));
    }

    static boolean putString(Context context, String key, String value) {
        String safeValue = value == null ? "" : value;
        try {
            if (Settings.System.canWrite(context)) {
                if (Settings.System.putString(
                        context.getContentResolver(), key, safeValue)) {
                    return true;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "direct Settings.System write failed, trying root", t);
        }

        return runRoot("settings put system " + key + " " + shellQuote(safeValue));
    }

    static boolean restartSystemUi() {
        // SystemUI is a persistent process; system_server restarts it after the kill.
        // Cover the AOSP package name and the OPlus variant.
        return runRoot(
                "killed=0; "
                        + "for p in com.android.systemui com.oplus.systemui "
                        + "com.android.systemui:plugin; do "
                        + "pid=$(pidof \"$p\"); "
                        + "if [ -n \"$pid\" ]; then kill -9 $pid; killed=1; fi; "
                        + "done; [ \"$killed\" = \"1\" ]");
    }

    private static boolean runRoot(String command) {
        for (String su : SU_BINARIES) {
            Process process = null;
            Thread watchdog = null;
            try {
                process = new ProcessBuilder(su, "-c", command)
                        .redirectErrorStream(true)
                        .start();

                final Process startedProcess = process;
                watchdog = new Thread(() -> {
                    try {
                        Thread.sleep(ROOT_TIMEOUT_MS);
                        if (startedProcess.isAlive()) {
                            startedProcess.destroy();
                        }
                    } catch (InterruptedException ignored) {
                        // Command finished in time.
                    }
                }, "vbh-su-watchdog");
                watchdog.setDaemon(true);
                watchdog.start();

                StringBuilder output = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(process.getInputStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        output.append(line).append('\n');
                    }
                }

                int exitCode = process.waitFor();
                if (exitCode == 0) {
                    return true;
                }
                Log.w(TAG, "root command failed (" + su + ", exit " + exitCode
                        + "): " + command + "\n" + output);
                return false;
            } catch (IOException e) {
                // Try the next common su path.
            } catch (Throwable t) {
                Log.w(TAG, "root command error: " + command, t);
                return false;
            } finally {
                if (watchdog != null) {
                    watchdog.interrupt();
                }
                if (process != null) {
                    process.destroy();
                }
            }
        }
        return false;
    }

    private static String shellQuote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }
}
