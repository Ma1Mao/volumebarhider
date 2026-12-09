package com.volumebarhider;

/** Shared configuration keys. The module app writes Settings.System; SystemUI reads it. */
final class ModuleConfig {

    /**
     * Existing adb kill switch, stored in Settings.Global:
     * adb shell settings put global volume_bar_hider_enabled 0
     */
    static final String KEY_GLOBAL_ENABLED = "volume_bar_hider_enabled";

    /** 0 = hide always, 1 = hide only while the selected app is in the foreground. */
    static final String KEY_ONLY_TARGET = "volume_bar_hider_only_target";

    /** Package name selected in the module app. */
    static final String KEY_TARGET_PACKAGE = "volume_bar_hider_target_package";

    private ModuleConfig() {
    }
}
