package se.farmfield.healthbridge;

import android.content.*;
import android.content.pm.PackageManager;

public final class BridgeStartup extends BroadcastReceiver {
    static boolean enabled(Context context) {
        return context.getSharedPreferences("bridge", Context.MODE_PRIVATE).getBoolean("enabled", true);
    }
    static void enabled(Context context, boolean enabled) {
        context.getSharedPreferences("bridge", Context.MODE_PRIVATE).edit().putBoolean("enabled", enabled).apply();
    }
    static boolean start(Context context) {
        if (!enabled(context) || context.checkSelfPermission(HealthStore.READ) != PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(HealthStore.WRITE) != PackageManager.PERMISSION_GRANTED) return false;
        try {
            context.startForegroundService(new Intent(context, MealService.class));
            return true;
        } catch (RuntimeException error) {
            context.getSharedPreferences("bridge", Context.MODE_PRIVATE).edit()
                .putString("startError", "Android blocked automatic startup. Open Watch Meal Bridge.").apply();
            return false;
        }
    }
    @Override public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction()) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) { start(context);HealthExportWorker.schedule(context); }
    }
}
