package com.volumebarhider;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Configuration screen: choose "always hide" or "hide only while one app is foreground",
 * pick the app, and restart SystemUI.
 */
public final class MainActivity extends Activity {

    private static final int REQUEST_PICK_APP = 1001;

    private Switch onlyTargetSwitch;
    private TextView targetText;
    private TextView statusText;
    private Button pickButton;
    private Button restartButton;
    private Button permissionButton;

    /** Suppresses the switch listener while the UI is being refreshed from settings. */
    private boolean updatingUi;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildContent());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private View buildContent() {
        ScrollView scrollView = new ScrollView(this);
        scrollView.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(0, insets.getSystemWindowInsetTop(),
                    0, insets.getSystemWindowInsetBottom());
            return insets;
        });

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(20);
        root.setPadding(padding, padding, padding, padding);
        scrollView.addView(root);

        TextView title = text(R.string.app_name, 24, true);
        root.addView(title);

        TextView subtitle = text(R.string.ui_subtitle, 14, false);
        addWithTop(root, subtitle, 4);

        statusText = text(R.string.status_always, 16, true);
        addWithTop(root, statusText, 18);

        onlyTargetSwitch = new Switch(this);
        onlyTargetSwitch.setText(R.string.only_target);
        onlyTargetSwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        onlyTargetSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (updatingUi) {
                return;
            }
            saveOnlyTarget(isChecked);
        });
        addWithTop(root, onlyTargetSwitch, 20);

        targetText = text(R.string.target_none, 14, false);
        addWithTop(root, targetText, 6);

        pickButton = button(R.string.select_app);
        pickButton.setOnClickListener(v -> openPicker());
        addWithTop(root, pickButton, 10);

        permissionButton = button(R.string.grant_write_settings);
        permissionButton.setOnClickListener(v -> openWriteSettingsPermission());
        addWithTop(root, permissionButton, 10);

        restartButton = button(R.string.restart_systemui);
        restartButton.setOnClickListener(v -> confirmRestart());
        addWithTop(root, restartButton, 18);

        TextView help = text(R.string.help_text, 14, false);
        help.setTextIsSelectable(true);
        help.setLineSpacing(0f, 1.15f);
        addWithTop(root, help, 24);

        return scrollView;
    }

    private void refresh() {
        if (onlyTargetSwitch == null) {
            return;
        }

        updatingUi = true;
        try {
            boolean onlyTarget = SettingsStore.isOnlyTarget(this);
            String target = SettingsStore.getTargetPackage(this);

            onlyTargetSwitch.setChecked(onlyTarget);
            if (target.isEmpty()) {
                targetText.setText(R.string.target_none);
            } else {
                targetText.setText(getString(
                        R.string.target_selected, appLabel(target), target));
            }

            permissionButton.setVisibility(canWriteSettings() ? View.GONE : View.VISIBLE);
            updateStatus(onlyTarget, target);
        } finally {
            updatingUi = false;
        }
    }

    private void updateStatus(boolean onlyTarget, String target) {
        if (!SettingsStore.isGloballyEnabled(this)) {
            statusText.setText(R.string.status_global_disabled);
            return;
        }
        if (!onlyTarget) {
            statusText.setText(R.string.status_always);
            return;
        }
        if (target.isEmpty()) {
            statusText.setText(R.string.status_no_target);
            return;
        }
        statusText.setText(getString(R.string.status_only_target, appLabel(target)));
    }

    private void saveOnlyTarget(boolean onlyTarget) {
        onlyTargetSwitch.setEnabled(false);
        new Thread(() -> {
            boolean ok = SettingsStore.setOnlyTarget(MainActivity.this, onlyTarget);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                onlyTargetSwitch.setEnabled(true);
                if (!ok) {
                    showWriteError();
                } else if (onlyTarget
                        && SettingsStore.getTargetPackage(MainActivity.this).isEmpty()) {
                    openPicker();
                }
                refresh();
            });
        }, "vbh-save-mode").start();
    }

    private void openPicker() {
        startActivityForResult(
                new Intent(this, AppPickerActivity.class), REQUEST_PICK_APP);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_APP
                || resultCode != RESULT_OK
                || data == null) {
            return;
        }

        String packageName = data.getStringExtra(AppPickerActivity.EXTRA_PACKAGE);
        if (TextUtils.isEmpty(packageName)) {
            return;
        }

        new Thread(() -> {
            boolean ok = SettingsStore.setTargetPackage(
                    MainActivity.this, packageName);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (!ok) {
                    showWriteError();
                    return;
                }
                refresh();
                if (!SettingsStore.isOnlyTarget(MainActivity.this)) {
                    Toast.makeText(
                            MainActivity.this,
                            R.string.target_saved_hint,
                            Toast.LENGTH_LONG).show();
                }
            });
        }, "vbh-save-target").start();
    }

    private void confirmRestart() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.restart_title)
                .setMessage(R.string.restart_message)
                .setPositiveButton(R.string.restart_now, (dialog, which) -> restartSystemUi())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void restartSystemUi() {
        restartButton.setEnabled(false);
        restartButton.setText(R.string.restarting);
        new Thread(() -> {
            boolean ok = SettingsStore.restartSystemUi();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                restartButton.setEnabled(true);
                restartButton.setText(R.string.restart_systemui);
                Toast.makeText(
                        MainActivity.this,
                        ok ? R.string.restart_sent : R.string.restart_failed,
                        Toast.LENGTH_LONG).show();
            });
        }, "vbh-restart-systemui").start();
    }

    private void openWriteSettingsPermission() {
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Throwable ignored) {
                Toast.makeText(this, R.string.permission_page_unavailable,
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void showWriteError() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.write_failed_title)
                .setMessage(R.string.write_failed_message)
                .setPositiveButton(R.string.grant_write_settings,
                        (dialog, which) -> openWriteSettingsPermission())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private boolean canWriteSettings() {
        try {
            return Settings.System.canWrite(this);
        } catch (Throwable t) {
            return false;
        }
    }

    private String appLabel(String packageName) {
        try {
            PackageManager packageManager = getPackageManager();
            ApplicationInfo info = packageManager.getApplicationInfo(packageName, 0);
            return packageManager.getApplicationLabel(info).toString();
        } catch (Throwable t) {
            return packageName;
        }
    }

    private TextView text(int resId, float sizeSp, boolean bold) {
        TextView view = new TextView(this);
        view.setText(resId);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        if (bold) {
            view.setTypeface(null, Typeface.BOLD);
        }
        return view;
    }

    private Button button(int resId) {
        Button button = new Button(this);
        button.setText(resId);
        button.setAllCaps(false);
        return button;
    }

    private void addWithTop(LinearLayout parent, View child, int topDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(topDp);
        parent.addView(child, params);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
