package se.farmfield.healthbridge;

import android.content.Context;
import java.security.SecureRandom;

/**
 * Per-install watch relay pairing token. The token is generated on the phone
 * and shown in Settings so the watch app can be configured with it. No token
 * is compiled into the APK.
 */
final class Pairing {
    private static final String PREFS = "bridge", KEY = "pairing_token";

    private Pairing() {}

    /** Returns the stored 64-character lowercase hex token, creating one on first use. */
    static synchronized String token(Context context) {
        var prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String value = prefs.getString(KEY, "");
        if (!isValid(value)) {
            value = generate();
            prefs.edit().putString(KEY, value).commit();
        }
        return value;
    }

    /** Replaces the token; the caller restarts the relay so it binds with the new value. */
    static synchronized String rotate(Context context) {
        var prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String value = generate();
        prefs.edit().putString(KEY, value).commit();
        return value;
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
