// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.util.List;

/**
 * The iOS apps container as its own Android screen (the launcher shortcut "iOS apps",
 * and Settings > Apps). It only reads the guest root: listing the apps never boots iOS.
 * Each app is an instance from here: tapping one opens it (in the full system, or slim
 * when the toggle is on), and it can be pinned on the Android home screen as a separate
 * Android app (AppShortcut). Everything stays in this app's private files: no Android
 * system file is touched, and no Apple component is modified — the catalog reads the
 * firmware's bundles as they are.
 */
public final class AppsActivity extends Activity {
    private Ui ui;
    private LinearLayout body;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppLanguage.wrap(ThemePrefs.wrap(base)));
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ui = new Ui(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(ui.bg);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(ui.dp(16), ui.dp(20), ui.dp(16), ui.dp(24));
        scroll.addView(body);
        ui.column(body);
        setContentView(scroll);
        render();
    }

    private void render() {
        body.removeAllViews();
        ui.label(body, getString(R.string.apps_shortcut), 28, ui.textPrimary).setPadding(0, 0, 0, ui.dp(4));
        ui.paragraph(body, getString(R.string.apps_screen_detail));
        Device device = Device.current(this);
        if (!device.ios() || !device.installed(this)) {
            LinearLayout g = ui.card(body, null);
            ui.paragraph(g, getString(R.string.apps_no_firmware));
            return;
        }
        // Slim toggle: next boots use the minimal daemon set (fwprep job -slim) and,
        // for a firmware (re)install, only the files such a boot needs (fwprep install -slim).
        android.content.SharedPreferences panel = getSharedPreferences("panel", MODE_PRIVATE);
        LinearLayout g = ui.card(body, null);
        ui.switchRow(g, getString(R.string.apps_slim), getString(R.string.apps_slim_detail),
                panel.getBoolean(SettingsActivity.APPS_SLIM, false),
                (button, checked) -> panel.edit().putBoolean(SettingsActivity.APPS_SLIM, checked).apply());
        ui.paragraph(body, getString(R.string.apps_loading));
        File root = new File(device.home(this), "root");
        new Thread(() -> {
            List<IosApps.Entry> apps = IosApps.scan(root);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                // Drop the loading line (the last child), then list the apps.
                body.removeViewAt(body.getChildCount() - 1);
                if (apps.isEmpty()) {
                    LinearLayout empty = ui.card(body, getString(R.string.apps_container));
                    ui.paragraph(empty, getString(R.string.apps_empty));
                    return;
                }
                LinearLayout mine = null, builtins = null;
                for (IosApps.Entry e : apps) {
                    if (e.builtin) {
                        if (builtins == null) builtins = ui.card(body, getString(R.string.apps_builtin));
                    } else if (mine == null) mine = ui.card(body, getString(R.string.apps_container));
                    ui.row(e.builtin ? builtins : mine, e.label, e.bundleId, v -> appMenu(e));
                }
            });
        }, "scan ios apps").start();
    }

    /** One container app's choices: open it now, or pin it on the Android home screen as its own app. */
    private void appMenu(IosApps.Entry e) {
        Dialogs.Builder dialog = Dialogs.builder(this)
                .setTitle(e.label)
                .setMessage(e.bundleId + (e.builtin ? "\n" + getString(R.string.apps_builtin_detail) : ""))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.apps_open, (d, i) -> openContainerApp(e));
        if (AppShortcut.pinSupported(this))
            dialog.setNeutralButton(R.string.apps_add_home, (d, i) -> {
                try {
                    IosApps.instantiate(Kernel.home(this), e);
                } catch (IOException ex) {
                    Toast.makeText(this, R.string.apps_instantiate_failed, Toast.LENGTH_LONG).show();
                    return;
                }
                if (!AppShortcut.pin(this, e))
                    Toast.makeText(this, R.string.apps_pin_failed, Toast.LENGTH_LONG).show();
            });
        dialog.show();
    }

    /** Instantiates `e` and opens it in its own Android task (MainActivity boots iOS if needed). */
    private void openContainerApp(IosApps.Entry e) {
        try {
            IosApps.instantiate(Kernel.home(this), e);
        } catch (IOException ex) {
            android.util.Log.w("iDroid", "Cannot instantiate " + e.bundleId, ex);
        }
        boolean slim = getSharedPreferences("panel", MODE_PRIVATE)
                .getBoolean(SettingsActivity.APPS_SLIM, false);
        startActivity(slim
                ? AppShortcut.launchSlimIntent(this, e.bundleId)
                : AppShortcut.launchIntent(this, e.bundleId));
    }

    static void open(Context c) {
        c.startActivity(new Intent(c, AppsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
}
