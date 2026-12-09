package com.volumebarhider;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Lists launchable apps and returns the selected package name. */
public final class AppPickerActivity extends Activity {

    static final String EXTRA_PACKAGE = "package";

    private final List<AppEntry> allApps = new ArrayList<>();
    private final List<AppEntry> filteredApps = new ArrayList<>();

    private EditText search;
    private AppAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildContent());
    }

    private View buildContent() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(16);
        root.setPadding(padding, padding, padding, padding);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(padding, padding + insets.getSystemWindowInsetTop(),
                    padding, padding + insets.getSystemWindowInsetBottom());
            return insets;
        });

        TextView title = new TextView(this);
        title.setText(R.string.picker_title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title);

        search = new EditText(this);
        search.setHint(R.string.search_hint);
        search.setSingleLine(true);
        root.addView(search, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        Button manual = new Button(this);
        manual.setText(R.string.manual_package);
        manual.setAllCaps(false);
        manual.setOnClickListener(v -> openManualInput());
        root.addView(manual, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        ListView listView = new ListView(this);
        listView.setDividerHeight(1);
        root.addView(listView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        adapter = new AppAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < filteredApps.size()) {
                returnPackage(filteredApps.get(position).packageName);
            }
        });

        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                applyFilter(s.toString());
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        loadApps();
        return root;
    }

    private void loadApps() {
        new Thread(() -> {
            PackageManager packageManager = getPackageManager();
            Intent launcher = new Intent(Intent.ACTION_MAIN);
            launcher.addCategory(Intent.CATEGORY_LAUNCHER);

            List<ResolveInfo> resolved = packageManager.queryIntentActivities(launcher, 0);
            Map<String, AppEntry> unique = new LinkedHashMap<>();
            for (ResolveInfo info : resolved) {
                try {
                    ActivityInfo activityInfo = info.activityInfo;
                    if (activityInfo == null
                            || TextUtils.isEmpty(activityInfo.packageName)) {
                        continue;
                    }
                    if (unique.containsKey(activityInfo.packageName)) {
                        continue;
                    }

                    CharSequence label = info.loadLabel(packageManager);
                    Drawable icon = info.loadIcon(packageManager);
                    unique.put(activityInfo.packageName, new AppEntry(
                            activityInfo.packageName,
                            label == null ? activityInfo.packageName : label.toString(),
                            icon));
                } catch (Throwable ignored) {
                    // A broken package should not prevent the rest of the list from loading.
                }
            }

            List<AppEntry> loaded = new ArrayList<>(unique.values());
            Collections.sort(loaded, (left, right) ->
                    left.label.compareToIgnoreCase(right.label));

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                allApps.clear();
                allApps.addAll(loaded);
                applyFilter(search.getText().toString());
            });
        }, "vbh-load-apps").start();
    }

    private void applyFilter(String rawQuery) {
        String query = rawQuery == null
                ? "" : rawQuery.trim().toLowerCase(Locale.ROOT);
        filteredApps.clear();
        for (AppEntry entry : allApps) {
            if (query.isEmpty()
                    || entry.label.toLowerCase(Locale.ROOT).contains(query)
                    || entry.packageName.toLowerCase(Locale.ROOT).contains(query)) {
                filteredApps.add(entry);
            }
        }
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
    }

    private void openManualInput() {
        EditText input = new EditText(this);
        input.setHint(R.string.manual_package_hint);
        input.setSingleLine(true);

        int padding = dp(20);
        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setPadding(padding, 0, padding, 0);
        wrapper.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(this)
                .setTitle(R.string.manual_package)
                .setView(wrapper)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    String packageName = input.getText().toString().trim();
                    if (packageName.isEmpty()) {
                        return;
                    }
                    try {
                        getPackageManager().getPackageInfo(packageName, 0);
                        returnPackage(packageName);
                    } catch (Throwable t) {
                        Toast.makeText(
                                AppPickerActivity.this,
                                R.string.package_not_found,
                                Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void returnPackage(String packageName) {
        Intent data = new Intent();
        data.putExtra(EXTRA_PACKAGE, packageName);
        setResult(RESULT_OK, data);
        finish();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static final class AppEntry {
        final String packageName;
        final String label;
        final Drawable icon;

        AppEntry(String packageName, String label, Drawable icon) {
            this.packageName = packageName;
            this.label = label;
            this.icon = icon;
        }
    }

    private static final class ViewHolder {
        final ImageView icon;
        final TextView label;
        final TextView packageName;

        ViewHolder(ImageView icon, TextView label, TextView packageName) {
            this.icon = icon;
            this.label = label;
            this.packageName = packageName;
        }
    }

    private final class AppAdapter extends BaseAdapter {

        @Override
        public int getCount() {
            return filteredApps.size();
        }

        @Override
        public Object getItem(int position) {
            return filteredApps.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            ViewHolder holder;
            if (convertView == null) {
                LinearLayout row = new LinearLayout(AppPickerActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(dp(16), dp(10), dp(16), dp(10));

                ImageView icon = new ImageView(AppPickerActivity.this);
                icon.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
                row.addView(icon);

                LinearLayout textColumn = new LinearLayout(AppPickerActivity.this);
                textColumn.setOrientation(LinearLayout.VERTICAL);
                textColumn.setPadding(dp(12), 0, 0, 0);

                TextView label = new TextView(AppPickerActivity.this);
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
                label.setTypeface(null, Typeface.BOLD);

                TextView packageName = new TextView(AppPickerActivity.this);
                packageName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                packageName.setAlpha(0.65f);

                textColumn.addView(label);
                textColumn.addView(packageName);
                row.addView(textColumn, new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

                holder = new ViewHolder(icon, label, packageName);
                row.setTag(holder);
                convertView = row;
            } else {
                holder = (ViewHolder) convertView.getTag();
            }

            AppEntry entry = filteredApps.get(position);
            holder.icon.setImageDrawable(entry.icon);
            holder.label.setText(entry.label);
            holder.packageName.setText(entry.packageName);
            return convertView;
        }
    }
}
