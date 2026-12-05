/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * BuiltinApps: apps that are part of the image (the browser) but may be removed by the user, like on iOS:
 * "offload" (uninstall, the data is kept) and "delete" (uninstall and delete the data). Both only hide the app for the user
 * (pm uninstall --user 0), the apk stays in the system image, so an update does not bring it back. The only way back is "get" in the
 * app management page (pm install-existing); the data comes back too when it was kept. The host does the work (ctl/app_pkg), the answer is ctl/app_result: busy / ok / fail: <reason>. */
package com.embrith.home;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Handler;

final class BuiltinApps {
    static final String BROWSER = "com.embrith.browser";
    static final String ON = "on", REMOVED = "removed", NONE = "none";

    interface Done {
        void done(boolean ok, String reason);
    }

    private BuiltinApps() {
    }

    /** ON = installed, REMOVED = removed by the user, NONE = this image does not have the app. */
    @SuppressWarnings("deprecation")
    static String state(Context c) {
        try {
            ApplicationInfo ai = c.getPackageManager().getApplicationInfo(BROWSER, PackageManager.GET_UNINSTALLED_PACKAGES);
            if ((ai.flags & ApplicationInfo.FLAG_INSTALLED) != 0) return ON;
        } catch (PackageManager.NameNotFoundException e) {
            return NONE;
        }
        return REMOVED;
    }

    /** op = "offload", "delete" or "restore"; done runs on the main thread. */
    static void request(final Context c, final String op, final Done done) {
        Ctl.remove("app_result");
        Ctl.put("app_pkg", op + " " + BROWSER);
        final Handler h = new Handler();
        h.postDelayed(new Runnable() {
            private int polls;
            @Override public void run() {
                String r = Ctl.text("app_result");
                polls++;
                if ("ok".equals(r)) {
                    done.done(true, "");
                } else if (r.startsWith("fail")) {
                    done.done(false, r);
                } else if (polls > 60 || (r.length() == 0 && polls > 12)) {
                    done.done(false, "fail: no answer from the Kindle side");
                } else {
                    h.postDelayed(this, 500);
                }
            }
        }, 1000);
    }
}
