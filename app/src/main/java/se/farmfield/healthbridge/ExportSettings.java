package se.farmfield.healthbridge;

import android.content.Context;
import android.content.SharedPreferences;

/** Local export file, sync state, destination identity and Zepp Cloud status. */
final class ExportSettings {
    /** Explicit synchronization state; user-facing wording stays separate in status(). */
    enum State { IDLE, QUEUED, READING, PREPARING, WRITING, SUCCESS, PAUSED, PERMISSION_REQUIRED, FILE_UNAVAILABLE, RETRY_PENDING, FAILED }

    private static final String STATE_KEY = "export_state";
    final SharedPreferences prefs;

    enum Mode {
        HOURLY("Hourly sync on", "Hourly sync off", "Pause hourly sync", "Resume hourly sync",
                "Syncs roughly hourly on this phone. Android may adjust the timing to save battery."),
        FOREGROUND("Sync while app is open", "Sync paused", "Pause sync", "Resume sync",
                "Keep Health Bridge open to finish syncing. This device cannot read health data in the background.");

        final String active, inactive, pause, resume, description;
        Mode(String active, String inactive, String pause, String resume, String description) {
            this.active = active;
            this.inactive = inactive;
            this.pause = pause;
            this.resume = resume;
            this.description = description;
        }
        String label(boolean enabled) { return enabled ? active : inactive; }
    }

    static Mode mode(Context context) {
        return HealthExportReader.supportsBackground(context) ? Mode.HOURLY : Mode.FOREGROUND;
    }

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

    /** Incremented whenever the destination file is chosen or cleared. */
    long localRevision() {
        return prefs.getLong("local_revision", 0L);
    }

    boolean sameDestination(String uri, long revision) {
        return localRevision() == revision && localUri().equals(uri);
    }

    /** Choosing a new file starts a new destination history: no inherited last-success timestamp. */
    void setLocalFile(String uri, String name) {
        synchronized (prefs) {
            long revision = localRevision() + 1;
            prefs.edit()
                    .putString("local_uri", uri)
                    .putString("local_name", name)
                    .putLong("local_revision", revision)
                    .putBoolean("enabled", true)
                    .remove("last_success")
                    .putString(STATE_KEY, State.QUEUED.name())
                    .putString("status", "Health file selected. Initial sync is queued.")
                    .apply();
        }
    }

    void clearLocalFile() {
        synchronized (prefs) {
            long revision = localRevision() + 1;
            prefs.edit()
                    .remove("local_uri").remove("local_name").remove("last_success")
                    .putLong("local_revision", revision)
                    .putBoolean("enabled", false)
                    .putString(STATE_KEY, State.IDLE.name())
                    .putString("status", "No health file chosen yet.")
                    .apply();
        }
    }

    void update(State state, String status) {
        prefs.edit().putString(STATE_KEY, state.name()).putString("status", status).apply();
    }

    void status(String text) {
        prefs.edit().putString("status", text).apply();
    }

    String status() {
        // Old versions persisted scheduling details even on foreground-only devices.
        String text = prefs.getString("status", "No health file chosen yet.");
        return switch (text) {
            case "Up to date. Hourly export is enabled." -> "Up to date.";
            case "Hourly export paused. Update health file or Resume hourly sync to continue." -> "Sync paused.";
            case "Hourly sync on. The next sync will update the health file." -> "Sync queued.";
            default -> text;
        };
    }

    State state() {
        String stored = prefs.getString(STATE_KEY, "");
        if (stored.isEmpty()) {
            // Upgrade continuity from preferences written before explicit states existed.
            return status().startsWith("Up to date") ? State.SUCCESS : State.IDLE;
        }
        try { return State.valueOf(stored); }
        catch (IllegalArgumentException unknown) { return State.IDLE; }
    }

    void state(State state) {
        prefs.edit().putString(STATE_KEY, state.name()).apply();
    }

    /** Last successful write for the currently selected destination file. */
    String lastSuccess() {
        return prefs.getString("last_success", "");
    }

    void success(String completedAt) {
        prefs.edit().putString("last_success", completedAt)
                .putString(STATE_KEY, State.SUCCESS.name())
                .putString("status", "Up to date.")
                .apply();
    }

    void pause() {
        prefs.edit().putBoolean("enabled", false)
                .putString(STATE_KEY, State.PAUSED.name())
                .putString("status", "Sync paused.")
                .apply();
    }

    /**
     * Monotonic request counter: every manual/foreground sync request increments it. A worker
     * snapshots the counter before a pass and records the handled generation, so requests made
     * while work is running are never consumed and discarded.
     */
    long requestSync() {
        synchronized (prefs) {
            long next = prefs.getLong("sync_request_generation", 0L) + 1;
            prefs.edit().putLong("sync_request_generation", next).apply();
            return next;
        }
    }

    long requestSyncGeneration() {
        synchronized (prefs) { return prefs.getLong("sync_request_generation", 0L); }
    }

    long handledGeneration() {
        synchronized (prefs) { return prefs.getLong("sync_handled_generation", 0L); }
    }

    void handledGeneration(long generation) {
        synchronized (prefs) {
            if (generation > prefs.getLong("sync_handled_generation", 0L)) {
                prefs.edit().putLong("sync_handled_generation", generation).apply();
            }
        }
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
