/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Embrith contributors
 *
 * StatusService: Service that watches the control directory and reacts to what the Kindle side asks for, in front
 * of every app (pull-down panel, USB page and others). */
package com.embrith.home;

import android.app.Service;
import android.content.Intent;
import android.os.FileObserver;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import java.io.File;

/**
 * Watches the control directory and reacts to what the Kindle side asks for, in front of every app: the pull-down from the top edge
 * (kgest creates the file ctl/statusbar) opens the pull-down panel (a floating window over the page), or closes it when it is already shown; USB, sleep and wake.
 */
public class StatusService extends Service {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private FileObserver observer;

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent i, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        long boot = System.currentTimeMillis();
        SleepLog.end(this, boot);   // a sleep still open at start: the device was off meanwhile
        // The host leaves the time Android was stopped at (stop.sh): the time until now is a pause, an app in front at that moment
        // never got its "paused" event.
        File stopped = new File(new File(Ctl.DIR).getParentFile(), "stopped");
        long stoppedAt = 0;
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(stopped));
            try {
                long at = Long.parseLong(r.readLine().trim()) * 1000L;
                if (at > 0 && at < boot) { SleepLog.addClosed(this, at, boot); stoppedAt = at; }
            } finally {
                r.close();
            }
        } catch (Exception x) {
            // no marker (power loss, first start) or damaged: nothing to add
        }
        stopped.delete();
        com.embrith.library.ReadTime.closeOpen(this, stoppedAt);   // the book that was in front when Android was stopped
        WhiteBg.start(getApplication());
        observer = new FileObserver(Ctl.DIR, FileObserver.CREATE | FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE) {
            @Override
            public void onEvent(int event, String path) {
                if (path == null) return;
                if ("status".equals(path)) { StatusBus.changed(); return; }
                if (!"statusbar".equals(path) && !"menu".equals(path) && !"sleeping".equals(path) && !"wake".equals(path)
                        && !"usb".equals(path) && !"usb_off".equals(path) && !"power_menu".equals(path)) return;
                if (!new File(Ctl.DIR, path).delete()) return;      // CREATE and CLOSE_WRITE both arrive: only the first one finds the file
                if ("sleeping".equals(path)) SleepLog.begin(StatusService.this, System.currentTimeMillis());   // for the screen time: the sleep is not time in front
                else if ("wake".equals(path)) SleepLog.end(StatusService.this, System.currentTimeMillis());
                final String what = path;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        handleRequest(what);
                    }
                });
            }
        };
        observer.startWatching();
        if (new File(Ctl.DIR, "usb").delete()) handleRequest("usb");      // written before this service was up
    }

    @Override
    public void onDestroy() {
        if (observer != null) observer.stopWatching();
        WhiteBg.stop();
        super.onDestroy();
    }

    private void handleRequest(String what) {
        if ("usb".equals(what)) {                     // Kindle side: a computer is connected over USB
            MenuActivity.closeHome();
            UsbActivity.active = true;
            openActivity(UsbActivity.class);
        } else if ("usb_off".equals(what)) {
            UsbActivity.close();
        } else if ("power_menu".equals(what)) {       // kgest: top left corner held; works over the USB page too
            openPowerMenu();
        } else if (UsbActivity.active && !"sleeping".equals(what) && !"wake".equals(what)) {
            return;                                   // the USB page is exclusive: no settings home
        } else if ("statusbar".equals(what)) {
            if (PanelWindow.shown() || MenuActivity.panelShown()) {
                MenuActivity.closePanel();
            } else {
                Ctl.put("turn", System.currentTimeMillis() + " u");   // a UI update, not a page turn
                if (!PanelWindow.show(this)) {                        // a floating window over the page: the page below is not left
                    Intent i = new Intent(this, PanelActivity.class).putExtra("panel", true);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                }
            }
        } else if ("menu".equals(what)) {
            openActivity(MenuActivity.class);
        } else if ("sleeping".equals(what)) {         // Kindle side: going to sleep (power button, cover, menu, idle)
            MenuActivity.closeHome();
            openActivity(SleepActivity.class);
        } else if ("wake".equals(what)) {
            SleepActivity.close();
        }
    }

    private void openActivity(Class<?> cls) {
        Intent i = new Intent(this, cls);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }

    /** The corner hold must always give a way out: own task cleared on every start, and the exit itself when the menu has not come up after 5 s. */
    private void openPowerMenu() {
        final long t0 = SystemClock.elapsedRealtime();
        Intent i = new Intent(this, PowerMenuActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        try { startActivity(i); } catch (RuntimeException e) { Ctl.request("exit"); return; }
        handler.postDelayed(new Runnable() {
            @Override public void run() { if (PowerMenuActivity.shownAt < t0) Ctl.request("exit"); }
        }, 5000);
    }
}
