package com.volumebarhider;

import android.app.ActivityManager;
import android.app.AndroidAppHelper;
import android.app.KeyguardManager;
import android.content.ComponentName;
import android.content.Context;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Hides only the system volume panel (the bar that appears when a volume key is pressed).
 *
 * <p>The primary hook is implementation-agnostic: every window of type
 * {@code TYPE_VOLUME_OVERLAY} (2020) is made fully transparent and
 * non-touchable/non-focusable before it is added. This works even if ColorOS renames or
 * replaces its volume dialog classes. A small set of known dialog classes is also hooked
 * at {@code show()}, as a second line of defence for builds that render the panel inside
 * another window.</p>
 *
 * <p>Audio is never touched: volume keys and the audio service keep working normally.</p>
 */
public final class VolumeBarHider implements IXposedHookLoadPackage {

    private static final String TAG = "VolumeBarHider";

    /**
     * WindowManager.LayoutParams.TYPE_VOLUME_OVERLAY is a hidden framework constant and
     * therefore not present in the public android.jar. Its numeric value is stable at 2020.
     */
    private static final int TYPE_VOLUME_OVERLAY = 2020;

    /** ColorOS/OnePlus SystemUI normally uses com.android.systemui. */
    private static final String[] TARGET_PACKAGES = {
            "com.android.systemui",
            "com.oplus.systemui"
    };

    /**
     * Known volume-dialog class names across AOSP and ColorOS. Missing classes are ignored,
     * so the list may contain names from several ROM generations.
     */
    private static final String[] VOLUME_DIALOG_CLASSES = {
            "com.android.systemui.volume.VolumeDialogImpl",
            "com.android.systemui.volume.VolumeDialog",
            "com.android.systemui.volume.VolumePanel",
            "com.oplus.systemui.volume.OplusVolumeDialogImpl",
            "com.oplus.systemui.volume.OplusVolumeDialog",
            "com.oplus.systemui.volume.OplusVolumePanel",
            "com.oplus.systemui.volume.VolumeDialogImpl",
            "com.oplus.systemui.volume.VolumeDialog",
            "com.oplus.systemui.volume.VolumePanel"
    };

    private static volatile boolean sLoggedWindow = false;
    private static volatile boolean sLoggedForegroundError = false;
    private static final Set<String> sHookedMethods = new HashSet<>();

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!isTargetPackage(lpparam.packageName)) {
            return;
        }

        log("loading in " + lpparam.packageName + " / " + lpparam.processName);

        try {
            hookWindowManager(lpparam.classLoader);
        } catch (Throwable t) {
            log("WindowManager hook failed", t);
        }

        try {
            hookVolumeDialogs(lpparam.classLoader);
        } catch (Throwable t) {
            log("volume dialog hook failed", t);
        }
    }

    private static boolean isTargetPackage(String packageName) {
        for (String target : TARGET_PACKAGES) {
            if (target.equals(packageName)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Hooks the two WindowManagerGlobal entry points that receive the final LayoutParams
     * of every window: addView and updateViewLayout. Only volume-overlay windows are changed.
     */
    private static void hookWindowManager(ClassLoader classLoader) {
        int hookCount = hookWindowMethods("android.view.WindowManagerGlobal", classLoader);
        if (hookCount == 0) {
            // Very old or heavily modified frameworks may hide/rename the global
            // implementation. WindowManagerImpl is the public per-context facade and
            // forwards to the same place, so it is a useful fallback.
            log("falling back to android.view.WindowManagerImpl");
            hookWindowMethods("android.view.WindowManagerImpl", classLoader);
        }
    }

    private static int hookWindowMethods(String className, ClassLoader classLoader) {
        Class<?> clazz;
        try {
            clazz = XposedHelpers.findClass(className, classLoader);
        } catch (Throwable t) {
            log(className + " not found", t);
            return 0;
        }

        Method[] methods;
        try {
            methods = clazz.getDeclaredMethods();
        } catch (Throwable t) {
            log("could not enumerate " + className, t);
            return 0;
        }

        int hookCount = 0;
        for (Method method : methods) {
            String name = method.getName();
            if (!"addView".equals(name) && !"updateViewLayout".equals(name)) {
                continue;
            }

            Class<?>[] parameterTypes = method.getParameterTypes();
            if (parameterTypes.length < 2
                    || !View.class.isAssignableFrom(parameterTypes[0])
                    || !ViewGroup.LayoutParams.class.isAssignableFrom(parameterTypes[1])) {
                continue;
            }

            try {
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isEnabled()) {
                            return;
                        }

                        Object layoutParams = param.args[1];
                        if (!(layoutParams instanceof WindowManager.LayoutParams)) {
                            return;
                        }

                        WindowManager.LayoutParams lp =
                                (WindowManager.LayoutParams) layoutParams;
                        Object view = param.args[0];
                        if (!isVolumeWindow(lp, view)) {
                            return;
                        }

                        hideWindow(lp, view);
                    }
                });
                hookCount++;
                log("hooked " + className + "#" + name + signatureOf(method));
            } catch (Throwable t) {
                log("could not hook " + className + "#" + name, t);
            }
        }

        if (hookCount == 0) {
            log("no " + className + " addView/updateViewLayout overload was hooked");
        }
        return hookCount;
    }

    private static void hookVolumeDialogs(ClassLoader classLoader) {
        for (String className : VOLUME_DIALOG_CLASSES) {
            Class<?> clazz;
            try {
                clazz = XposedHelpers.findClass(className, classLoader);
            } catch (Throwable ignored) {
                // Expected on most ROMs: only one or two of the candidates exist.
                continue;
            }

            Method[] methods;
            try {
                methods = clazz.getDeclaredMethods();
            } catch (Throwable t) {
                log("could not enumerate " + className, t);
                continue;
            }

            for (Method method : methods) {
                String name = method.getName();
                if (!"show".equals(name) && !"showH".equals(name)) {
                    continue;
                }
                if (method.getReturnType() != void.class) {
                    continue;
                }

                Class<?>[] parameterTypes = method.getParameterTypes();
                if (parameterTypes.length > 1) {
                    continue;
                }
                if (parameterTypes.length == 1
                        && parameterTypes[0] != int.class
                        && parameterTypes[0] != boolean.class
                        && !parameterTypes[0].isEnum()) {
                    continue;
                }

                String key = clazz.getName() + "#" + name + signatureOf(method);
                synchronized (sHookedMethods) {
                    if (sHookedMethods.contains(key)) {
                        continue;
                    }
                    sHookedMethods.add(key);
                }

                try {
                    XposedBridge.hookMethod(method, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (isEnabled()) {
                                param.setResult(null);
                            }
                        }
                    });
                    log("hooked " + key);
                } catch (Throwable t) {
                    log("could not hook " + key, t);
                }
            }
        }
    }

    private static boolean isVolumeWindow(WindowManager.LayoutParams lp, Object view) {
        if (lp.type == TYPE_VOLUME_OVERLAY) {
            return true;
        }

        // ColorOS sometimes gives the panel a different window type but keeps a
        // "Volume..." title. Keep this match narrow so no unrelated SystemUI window
        // (for example a media volume slider inside the notification shade) is hidden.
        CharSequence title = lp.getTitle();
        if (title != null) {
            String text = title.toString().toLowerCase(Locale.ROOT);
            if (text.contains("volumedialog")
                    || text.contains("volume dialog")
                    || text.contains("volume_dialog")
                    || text.contains("volumepanel")
                    || text.contains("volume panel")
                    || text.contains("volume_panel")) {
                return true;
            }
        }

        if (view != null) {
            String viewName = view.getClass().getName().toLowerCase(Locale.ROOT);
            return viewName.contains("volumedialog")
                    || viewName.contains("volume_dialog")
                    || viewName.contains("volumepanel")
                    || viewName.contains("volume_panel");
        }
        return false;
    }

    private static void hideWindow(WindowManager.LayoutParams lp, Object view) {
        // alpha=0 hides the window surface; dimAmount=0 removes any dim layer it
        // requested. NOT_TOUCHABLE keeps the invisible window from swallowing taps,
        // and NOT_FOCUSABLE keeps it from taking key focus.
        lp.alpha = 0f;
        lp.dimAmount = 0f;
        lp.flags &= ~WindowManager.LayoutParams.FLAG_DIM_BEHIND;
        lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;

        if (!sLoggedWindow) {
            sLoggedWindow = true;
            String viewName = view == null ? "null" : view.getClass().getName();
            log("hiding volume window: type=" + lp.type
                    + " title=" + lp.getTitle()
                    + " view=" + viewName);
        }
    }

    private static boolean isEnabled() {
        Context context = AndroidAppHelper.currentApplication();
        if (context == null) {
            return true;
        }

        try {
            // Existing adb kill switch: settings put global volume_bar_hider_enabled 0
            if (Settings.Global.getInt(
                    context.getContentResolver(),
                    ModuleConfig.KEY_GLOBAL_ENABLED, 1) == 0) {
                return false;
            }

            boolean onlyTarget = Settings.System.getInt(
                    context.getContentResolver(),
                    ModuleConfig.KEY_ONLY_TARGET, 0) != 0;
            if (!onlyTarget) {
                return true;
            }

            String target = Settings.System.getString(
                    context.getContentResolver(),
                    ModuleConfig.KEY_TARGET_PACKAGE);
            if (target == null || target.isEmpty()) {
                return false;
            }

            return isForegroundPackage(context, target);
        } catch (Throwable t) {
            log("could not evaluate configuration", t);
            return true;
        }
    }

    /**
     * Checks the top activity only when the volume panel is about to be shown. This avoids
     * a polling thread and makes "close the app" behave naturally: the next volume key
     * press sees the new foreground package and the panel is shown again.
     */
    @SuppressWarnings("deprecation")
    private static boolean isForegroundPackage(Context context, String targetPackage) {
        try {
            // On the lock screen the last app may still be the top task, but it is not
            // actually in the foreground. Let the volume panel show there.
            KeyguardManager keyguardManager =
                    (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
            if (keyguardManager != null && keyguardManager.isKeyguardLocked()) {
                return false;
            }

            ActivityManager activityManager =
                    (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (activityManager == null) {
                return false;
            }

            List<ActivityManager.RunningTaskInfo> tasks =
                    activityManager.getRunningTasks(1);
            if (tasks == null || tasks.isEmpty()) {
                return false;
            }

            ComponentName topActivity = tasks.get(0).topActivity;
            return topActivity != null
                    && targetPackage.equals(topActivity.getPackageName());
        } catch (Throwable t) {
            if (!sLoggedForegroundError) {
                sLoggedForegroundError = true;
                log("could not determine the foreground app", t);
            }
            return false;
        }
    }

    private static String signatureOf(Method method) {
        StringBuilder builder = new StringBuilder("(");
        Class<?>[] types = method.getParameterTypes();
        for (int i = 0; i < types.length; i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(types[i].getSimpleName());
        }
        return builder.append(')').toString();
    }

    private static void log(String message) {
        Log.i(TAG, message);
        try {
            XposedBridge.log(TAG + ": " + message);
        } catch (Throwable ignored) {
            // XposedBridge is always available inside a module, but never let logging
            // break the hook.
        }
    }

    private static void log(String message, Throwable throwable) {
        Log.e(TAG, message, throwable);
        try {
            XposedBridge.log(TAG + ": " + message);
            XposedBridge.log(throwable);
        } catch (Throwable ignored) {
            // See above.
        }
    }
}
