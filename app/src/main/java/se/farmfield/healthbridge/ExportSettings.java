package se.farmfield.healthbridge;

import android.content.Context;
import android.content.SharedPreferences;

/** Local export file, hourly sync state and Zepp Cloud connection status. */
final class ExportSettings {
    final SharedPreferences prefs;

    ExportSettings(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences("health_export", Context.MODE_PRIVATE);
    }

    boolean enabled() {
        return prefs.getBoolean("enabled", false) && !localUri().isEmpty();
    }

    void enabled(boolean on) {
        prefs.edit().putBoolean("enabled", on).apply();
    }

    String localUri() {
        return prefs.getString("local_uri", "");
    }

    String localName() {
        String name = prefs.getString("local_name", "");
        return name.isEmpty() ? ExportFile.DEFAULT_NAME : name;
    }

    void setLocalFile(String uri, String name) {
        prefs.edit().putString("local_uri", uri).putString("local_name", name).putBoolean("enabled", true).apply();
    }

    void clearLocalFile() {
        prefs.edit().remove("local_uri").remove("local_name").putBoolean("enabled", false).apply();
    }

    void status(String text) {
        prefs.edit().putString("status", text).apply();
    }

    String status() {
        return prefs.getString("status", "No health file chosen yet.");
    }

    String lastSuccess() {
        return prefs.getString("last_success", "");
    }

    String zeppEmail() {
        return prefs.getString("zepp_email", "");
    }

    String zeppCountry() {
        return prefs.getString("zepp_country", "");
    }

    void zeppIdentity(String email, String country) {
        prefs.edit().putString("zepp_email", email == null ? "" : email).putString("zepp_country", country == null ? "" : country).apply();
    }

    void zeppStatus(String text) {
        prefs.edit().putString("zepp_status", text).apply();
    }

    String zeppStatus() {
        return prefs.getString("zepp_status", "Connect once to keep last night's sleep current.");
    }
}
