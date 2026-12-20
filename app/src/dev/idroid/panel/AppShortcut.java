// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.os.Build;

/**
 * The Android-home-screen side of a container instance (IosApps): a pinned shortcut whose
 * tap is indistinguishable from opening a separate Android app per iOS app. It carries no
 * app data of its own: MainActivity boots iOS if needed and opens the bundle (OPEN_APP),
 * so the shortcut, the Settings row and an {@code idroid://app/<bundleId>} link all land
 * in the same place. iOS itself cannot be split per app (see IosApps), so the instances
 * share the one guest system and its per-app iOS containers, exactly as on an iPhone.
 */
final class AppShortcut {
    static final String ACTION = "dev.idroid.panel.OPEN_APP";
    static final String EXTRA_BUNDLE = "bundle";
    /** App-only prototype: the guest path of the one executable to boot instead of launchd. */
    static final String EXTRA_GUEST_EXE = "guest_exe";

    private AppShortcut() { }

    /** The intent that opens `bundleId` in iOS, as a pinned shortcut or a deep link sends it. */
    static Intent launchIntent(Context c, String bundleId) {
        return new Intent(c, MainActivity.class)
                .setAction(ACTION)
                .putExtra(EXTRA_BUNDLE, bundleId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
    }

    /** The app-only prototype's intent: boot `guestExe` as the one guest program (no launchd). */
    static Intent launchAppOnlyIntent(Context c, String bundleId, String guestExe) {
        return launchIntent(c, bundleId).putExtra(EXTRA_GUEST_EXE, guestExe);
    }

    /** Whether this device's launcher accepts pinned shortcuts (Android 8+, with a launcher that answers). */
    static boolean pinSupported(Context c) {
        if (Build.VERSION.SDK_INT < 26) return false;
        ShortcutManager manager = c.getSystemService(ShortcutManager.class);
        return manager != null && manager.isRequestPinShortcutSupported();
    }

    /**
     * Pins `e` on the Android home screen (the launcher asks first, as for any app).
     * The bundle's own PNG icon when it decodes, else the app's icon: a shortcut is only
     * useful when the user can tell the apps apart at a glance.
     */
    static boolean pin(Context c, IosApps.Entry e) {
        if (!pinSupported(c)) return false;
        ShortcutManager manager = c.getSystemService(ShortcutManager.class);
        Icon icon = null;
        if (e.icon != null && e.icon.isFile()) {
            Bitmap bitmap = BitmapFactory.decodeFile(e.icon.getPath());
            if (bitmap != null && bitmap.getWidth() > 0 && bitmap.getHeight() > 0) {
                int size = 192;
                if (bitmap.getWidth() != size || bitmap.getHeight() != size)
                    bitmap = Bitmap.createScaledBitmap(bitmap, size, size, true);
                icon = Icon.createWithBitmap(bitmap);
            }
        }
        if (icon == null) icon = Icon.createWithResource(c, R.mipmap.ic_launcher);
        ShortcutInfo info = new ShortcutInfo.Builder(c, "ios-" + e.bundleId)
                .setShortLabel(e.label)
                .setLongLabel(e.label)
                .setIcon(icon)
                .setIntent(launchIntent(c, e.bundleId))
                .build();
        return manager.requestPinShortcut(info, null);
    }
}
