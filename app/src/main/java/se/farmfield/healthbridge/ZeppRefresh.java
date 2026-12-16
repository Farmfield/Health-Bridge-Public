package se.farmfield.healthbridge;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;

/** A best-effort Zepp lifecycle nudge, independent of the confirmed nutrition write. */
final class ZeppRefresh {
    static final String PACKAGE = "com.huami.watch.hmwatchmanager";
    private final Context context;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    static final long MINIMIZE_DELAY_MS = 10000;
    private Runnable minimize;

    ZeppRefresh(Context context) {
        this.context = context.getApplicationContext();
        prefs = context.getSharedPreferences("zepp_refresh", Context.MODE_PRIVATE);
        // Retire deferred launches from 0.4.11. Unlocking must never trigger a popup.
        prefs.edit().remove("pending").apply();
    }

    synchronized void confirmed(String id) {
        // HTTP retries and Check save must never reopen Zepp for the same operation.
        if (prefs.getBoolean("handled_" + id, false)) return;
        if (!prefs.edit().putBoolean("handled_" + id, true).commit()) return;
        main.post(this::openNow);
    }

    private synchronized void openNow() {
        if (!Settings.canDrawOverlays(context)) { status("Auto-open permission needed"); return; }
        Intent launch = context.getPackageManager().getLaunchIntentForPackage(PACKAGE);
        if (launch == null) { status("Zepp is not installed"); return; }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            if (minimize != null) main.removeCallbacks(minimize);
            boolean locked = context.getSystemService(KeyguardManager.class).isKeyguardLocked();
            long launchedAt = SystemClock.elapsedRealtime();
            context.startActivity(launch);
            prefs.edit().putLong("lastLaunchAt", System.currentTimeMillis())
                .putString("status", "Zepp refresh requested").apply();
            android.util.Log.i("ZeppRefresh", "Launch requested; auto-minimize only while locked");
            if (locked) {
                minimize = () -> {
                    // Never interrupt an unlocked phone. Also discard a callback suspended
                    // by sleep rather than unexpectedly navigating Home much later.
                    if (!context.getSystemService(KeyguardManager.class).isKeyguardLocked() ||
                        SystemClock.elapsedRealtime() - launchedAt > MINIMIZE_DELAY_MS + 3000) return;
                    try {
                        context.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        android.util.Log.i("ZeppRefresh", "Returned Home behind lock screen");
                    } catch (RuntimeException error) { status("Zepp refresh requested; minimize unavailable"); }
                };
                main.postDelayed(minimize, MINIMIZE_DELAY_MS);
            }
        } catch (RuntimeException error) { status("Unable to open Zepp; no deferred retry"); }
    }

    private void status(String message) { prefs.edit().putString("status", message).apply(); }

    static String description(Context context) {
        if (!Settings.canDrawOverlays(context)) return "Zepp auto-open  ·  Permission needed";
        return "Zepp auto-open  ·  Ready";
    }
}
