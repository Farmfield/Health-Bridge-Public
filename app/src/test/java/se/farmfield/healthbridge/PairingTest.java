package se.farmfield.healthbridge;

import android.app.Application;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

/** The relay token is generated per install, stored on the phone and never compiled in. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
public class PairingTest {
    Application app;

    @Before public void setup() {
        app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("bridge", 0).edit().clear().commit();
    }

    @After public void cleanup() {
        app.getSharedPreferences("bridge", 0).edit().clear().commit();
    }

    @Test public void firstUseGeneratesAndPersistsA64CharacterLowercaseHexToken() {
        String token = Pairing.token(app);
        assertTrue(Pairing.isValid(token));
        assertEquals(64, token.length());
        assertTrue(token.matches("[0-9a-f]{64}"));
        assertEquals("Token is stable for the same install", token, Pairing.token(app));
        assertEquals(token, app.getSharedPreferences("bridge", 0).getString("pairing_token", ""));
    }

    @Test public void freshInstallsRotateAndRejectMalformedStoredTokens() {
        String first = Pairing.token(app);
        app.getSharedPreferences("bridge", 0).edit().clear().commit();
        String second = Pairing.token(app);
        assertNotEquals("A fresh install must not reuse the previous token", first, second);
        // A placeholder/legacy value is never accepted as a usable token.
        app.getSharedPreferences("bridge", 0).edit().putString("pairing_token", "REPLACE_WITH_64_HEX_CHARACTER_PAIRING_TOKEN").commit();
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
    }

    @Test public void portComesFromBuildConfigWithoutAnyBakedInToken() {
        assertEquals(52841, BuildConfig.RELAY_PORT);
        assertEquals(Pairing.port(), BuildConfig.RELAY_PORT);
    }
}
