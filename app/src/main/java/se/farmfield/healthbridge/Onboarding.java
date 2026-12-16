package se.farmfield.healthbridge;

import android.content.Context;

/** Stores whether the first-start setup guide has been completed. */
final class Onboarding {
    private static final String PREFS = "onboarding", KEY = "done";
    private final android.content.SharedPreferences prefs;

    Onboarding(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    boolean done() {
        return prefs.getBoolean(KEY, false);
    }

    void done(boolean value) {
        prefs.edit().putBoolean(KEY, value).apply();
    }

    static boolean done(Context context) {
        return new Onboarding(context).done();
    }

    static void markDone(Context context) {
        new Onboarding(context).done(true);
    }

    static void reset(Context context) {
        new Onboarding(context).done(false);
    }
}
