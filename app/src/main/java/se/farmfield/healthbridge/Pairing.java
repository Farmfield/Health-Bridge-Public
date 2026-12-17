package se.farmfield.healthbridge;

import android.content.Context;
import android.content.SharedPreferences;
import java.security.SecureRandom;

/**
 * Per-install watch relay pairing token. The token is generated on the phone
 * and shown in Settings so the watch app can be configured with it. No token
 * is compiled into the APK.
 *
 * SharedPreferences updates its in-memory map before commit() reports disk
 * failure, so the process-confirmed token stays authoritative and a failed
 * rotation restores the previous preference value in memory.
 */
final class Pairing {
    private static final String PREFS = "bridge", KEY = "pairing_token";
    private static volatile String confirmedToken;
    private static volatile boolean saveFailed;

    private Pairing() {}

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Returns the stored 64-character lowercase hex token, creating one on first use. */
    static synchronized String token(Context context) {
        return token(prefs(context));
    }

    static synchronized String token(SharedPreferences prefs) {
        if (isValid(confirmedToken)) return confirmedToken;
        String persisted = prefs.getString(KEY, "");
        if (isValid(persisted)) {
            confirmedToken = persisted;
            saveFailed = false;
            return persisted;
        }
        String generated = generate();
        boolean saved = prefs.edit().putString(KEY, generated).commit();
        confirmedToken = generated;
        saveFailed = !saved;
        return generated;
    }

    /** Replaces the persisted token. Returns false and restores the previous token if storage fails. */
    static synchronized boolean rotate(Context context) {
        return rotate(prefs(context));
    }

    static synchronized boolean rotate(SharedPreferences prefs) {
        String previous = token(prefs);
        String next = generate();
        boolean saved = prefs.edit().putString(KEY, next).commit();
        if (saved) {
            confirmedToken = next;
            saveFailed = false;
            return true;
        }
        // Undo the in-memory value SharedPreferencesImpl may already have published.
        prefs.edit().putString(KEY, previous).commit();
        confirmedToken = previous;
        saveFailed = true;
        return false;
    }

    /** True when the last token write could not be persisted to disk. */
    static boolean persistenceFailed() {
        return saveFailed;
    }

    static synchronized void resetForTests() {
        confirmedToken = null;
        saveFailed = false;
    }

    static String generate() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        var result = new StringBuilder(64);
        for (byte b : bytes) result.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return result.toString();
    }

    static boolean isValid(String value) {
        return value != null && value.matches("[0-9a-f]{64}");
    }

    static int port() {
        return BuildConfig.RELAY_PORT;
    }
}
