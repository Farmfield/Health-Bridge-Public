package se.farmfield.healthbridge.chatgpt;

import android.content.Context;
import android.content.SharedPreferences;

final class SettingsStore {
    private final SharedPreferences preferences;
    SettingsStore(Context context) { preferences = context.getSharedPreferences("healthbridge_report_settings", Context.MODE_PRIVATE); }
    String get(String key) { return preferences.getString(key, ""); }
    String get(String key, String fallback) { return preferences.getString(key, fallback); }
    void put(String key, String value) { preferences.edit().putString(key, value).apply(); }
}
