/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * AppsActivity: Lists the apps the user installed; a tap offers to uninstall one through the system confirmation
 * screen. Below them the built-in browser: offload (keep the data) or delete (and its data), and "get" it back when it is removed. */
package com.embrith.home;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.DialogInterface;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;

import java.util.Collections;
import java.util.List;

/** The apps the user installed; a tap offers to uninstall one (the system's own confirmation screen). */
public class AppsActivity extends Activity {
    private LinearLayout list, builtin;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout body = Ui.page(this, "应用管理", null);
        list = Ui.addGroup(body);
        builtin = Ui.addGroup(body);
    }

    @Override
    protected void onResume() {
        super.onResume();
        list.removeAllViews();
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN);
        main.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(main, 0);
        Collections.sort(apps, new ResolveInfo.DisplayNameComparator(pm));
        int n = 0;
        for (ResolveInfo ri : apps) {
            ApplicationInfo ai = ri.activityInfo.applicationInfo;
            if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
            n++;
            final String pkg = ri.activityInfo.packageName;
            Ui.add(list, Ui.row(this, String.valueOf(ri.loadLabel(pm)), "卸载", new View.OnClickListener() {
                @Override public void onClick(View v) {
                    startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg)));
                }
            }));
        }
        Ctl.setAppCount(n);   // coming back from the uninstall screen: the exact number, also 0
        Ctl.setAppCount(n);   // coming back from the uninstall screen: the exact number, also 0
        Ctl.setAppCount(n);   // coming back from the uninstall screen: the exact number, also 0
        if (n == 0) Ui.add(list, Ui.row(this, "没有自己安装的应用", "", null));
        showBuiltin();
    }

    /** The built-in browser: installed = "uninstall" (two ways), removed = "get" (the only way back; kept data returns with it). */
    private void showBuiltin() {
        builtin.removeAllViews();
        String st = BuiltinApps.state(this);
        builtin.setVisibility(BuiltinApps.NONE.equals(st) ? View.GONE : View.VISIBLE);
        if (BuiltinApps.ON.equals(st)) {
            Ui.add(builtin, Ui.row(this, "浏览器", "卸载", new View.OnClickListener() {
                @Override public void onClick(View v) { askRemove(); }
            }));
        } else if (BuiltinApps.REMOVED.equals(st)) {
            Ui.add(builtin, Ui.row(this, "浏览器", "获取", new View.OnClickListener() {
                @Override public void onClick(View v) { run("restore", "正在获取..."); }
            }));
        }
    }

    private void askRemove() {
        new Ui.Builder(this).setTitle("浏览器").setItems(new CharSequence[] { "卸载应用 (保留数据)", "删除应用 (同时删除数据)" },
                new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int which) {
                run(which == 0 ? "offload" : "delete", which == 0 ? "正在卸载..." : "正在删除...");
            }
        }).show();
    }

    private void run(String op, String msg) {
        Ui.toast(this, msg, false);
        BuiltinApps.request(this, op, new BuiltinApps.Done() {
            @Override public void done(boolean ok, String reason) {
                if (!ok) Ui.toast(AppsActivity.this, reason, true);
                showBuiltin();
            }
        });
    }
}
