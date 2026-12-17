package se.farmfield.healthbridge;

import android.app.Application;
import android.content.SharedPreferences;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import java.util.*;
import static org.junit.Assert.*;

/** The relay token is generated per install, stored on the phone and never compiled in. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
public class PairingTest {
    Application app;

    @Before public void setup() {
        app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("bridge", 0).edit().clear().commit();
        Pairing.resetForTests();
    }

    @After public void cleanup() {
        app.getSharedPreferences("bridge", 0).edit().clear().commit();
        Pairing.resetForTests();
    }

    @Test public void firstUseGeneratesAndPersistsA64CharacterLowercaseHexToken() {
        String token = Pairing.token(app);
        assertTrue(Pairing.isValid(token));
        assertEquals(64, token.length());
        assertTrue(token.matches("[0-9a-f]{64}"));
        assertEquals("Token is stable for the same install", token, Pairing.token(app));
        assertEquals(token, app.getSharedPreferences("bridge", 0).getString("pairing_token", ""));
        assertFalse(Pairing.persistenceFailed());
    }

    @Test public void freshInstallsRotateAndRejectMalformedStoredTokens() {
        String first = Pairing.token(app);
        app.getSharedPreferences("bridge", 0).edit().clear().commit();
        Pairing.resetForTests();
        String second = Pairing.token(app);
        assertNotEquals("A fresh install must not reuse the previous token", first, second);
        // A placeholder/legacy value is never accepted as a usable token.
        app.getSharedPreferences("bridge", 0).edit().putString("pairing_token", "REPLACE_WITH_64_HEX_CHARACTER_PAIRING_TOKEN").commit();
        Pairing.resetForTests();
        String repaired = Pairing.token(app);
        assertTrue(Pairing.isValid(repaired));
        assertNotEquals("REPLACE_WITH_64_HEX_CHARACTER_PAIRING_TOKEN", repaired);
        assertFalse(Pairing.isValid(null));
        assertFalse(Pairing.isValid("abc"));
        assertFalse(Pairing.isValid("A".repeat(64)));
    }

    @Test public void rotatingProducesADifferentValidTokenAndPersistsIt() {
        String before = Pairing.token(app);
        assertTrue(Pairing.rotate(app));
        String after = Pairing.token(app);
        assertTrue(Pairing.isValid(after));
        assertNotEquals(before, after);
        assertEquals(after, app.getSharedPreferences("bridge", 0).getString("pairing_token", ""));
        assertFalse(Pairing.persistenceFailed());
    }

    @Test public void portComesFromBuildConfigWithoutAnyBakedInToken() {
        assertEquals(52841, BuildConfig.RELAY_PORT);
        assertEquals(Pairing.port(), BuildConfig.RELAY_PORT);
    }

    @Test public void failedRotationKeepsConfirmedTokenAndRestoresPreferenceValue() {
        FakePrefs prefs = new FakePrefs();
        String initial = Pairing.token(prefs);
        assertTrue(Pairing.isValid(initial));
        assertFalse(Pairing.persistenceFailed());

        prefs.failCommit = true;
        assertFalse(Pairing.rotate(prefs));
        assertTrue(Pairing.persistenceFailed());
        assertEquals("Confirmed token stays authoritative while storage fails", initial, Pairing.token(prefs));
        assertEquals("In-memory preference value is restored to the previous token", initial, prefs.getString("pairing_token", ""));

        prefs.failCommit = false;
        assertTrue(Pairing.rotate(prefs));
        assertFalse(Pairing.persistenceFailed());
        String rotated = Pairing.token(prefs);
        assertNotEquals(initial, rotated);
        assertEquals(rotated, prefs.getString("pairing_token", ""));
    }

    @Test public void failedInitialPersistenceIsReportedAndStaysConsistentWithinTheProcess() {
        FakePrefs prefs = new FakePrefs();
        prefs.failCommit = true;
        String first = Pairing.token(prefs);
        assertTrue(Pairing.isValid(first));
        assertTrue("Initial persistence failure must be reported", Pairing.persistenceFailed());
        assertEquals("Repeated calls in this process stay consistent", first, Pairing.token(prefs));

        prefs.failCommit = false;
        Pairing.resetForTests();
        String afterRestart = Pairing.token(prefs);
        assertTrue(Pairing.isValid(afterRestart));
        assertFalse(Pairing.persistenceFailed());
        assertNotNull(afterRestart);
    }

    /** Simulates SharedPreferencesImpl publishing edits in memory before commit() reports disk failure. */
    static final class FakePrefs implements SharedPreferences {
        final Map<String, Object> data = new HashMap<>();
        boolean failCommit;

        @Override public Map<String, ?> getAll() { return new HashMap<>(data); }
        @Override public String getString(String key, String fallback) { Object value = data.get(key); return value instanceof String text ? text : fallback; }
        @Override @SuppressWarnings("unchecked") public Set<String> getStringSet(String key, Set<String> fallback) { Object value = data.get(key); return value instanceof Set<?> set ? (Set<String>) set : fallback; }
        @Override public int getInt(String key, int fallback) { Object value = data.get(key); return value instanceof Integer number ? number : fallback; }
        @Override public long getLong(String key, long fallback) { Object value = data.get(key); return value instanceof Long number ? number : fallback; }
        @Override public float getFloat(String key, float fallback) { Object value = data.get(key); return value instanceof Float number ? number : fallback; }
        @Override public boolean getBoolean(String key, boolean fallback) { Object value = data.get(key); return value instanceof Boolean flag ? flag : fallback; }
        @Override public boolean contains(String key) { return data.containsKey(key); }
        @Override public Editor edit() { return new FakeEditor(this); }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) { }
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) { }
    }

    static final class FakeEditor implements SharedPreferences.Editor {
        final FakePrefs prefs;
        final Map<String, Object> updates = new HashMap<>();
        final Set<String> removals = new HashSet<>();
        boolean clear;

        FakeEditor(FakePrefs prefs) { this.prefs = prefs; }
        @Override public SharedPreferences.Editor putString(String key, String value) { updates.put(key, value); return this; }
        @Override public SharedPreferences.Editor putStringSet(String key, Set<String> values) { updates.put(key, values); return this; }
        @Override public SharedPreferences.Editor putInt(String key, int value) { updates.put(key, value); return this; }
        @Override public SharedPreferences.Editor putLong(String key, long value) { updates.put(key, value); return this; }
        @Override public SharedPreferences.Editor putFloat(String key, float value) { updates.put(key, value); return this; }
        @Override public SharedPreferences.Editor putBoolean(String key, boolean value) { updates.put(key, value); return this; }
        @Override public SharedPreferences.Editor remove(String key) { removals.add(key); return this; }
        @Override public SharedPreferences.Editor clear() { clear = true; return this; }
        @Override public boolean commit() {
            if (clear) prefs.data.clear();
            for (String key : removals) prefs.data.remove(key);
            prefs.data.putAll(updates);
            return !prefs.failCommit;
        }
        @Override public void apply() { commit(); }
    }
}
