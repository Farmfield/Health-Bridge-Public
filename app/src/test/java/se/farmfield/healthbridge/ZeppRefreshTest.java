package se.farmfield.healthbridge;

import android.app.Application;
import android.app.KeyguardManager;
import android.content.*;
import android.content.pm.*;
import android.os.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowSettings;
import java.time.Duration;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,manifest=Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
public class ZeppRefreshTest {
    Application app;
    ZeppRefresh refresh;
    @Before public void setup() {
        app=RuntimeEnvironment.getApplication();
        app.getSharedPreferences("zepp_refresh",0).edit().clear().commit();
        ShadowSettings.setCanDrawOverlays(true);
        shadowOf(app.getSystemService(KeyguardManager.class)).setKeyguardLocked(false);
        shadowOf(app.getSystemService(PowerManager.class)).setIsInteractive(true);
        var resolve=new ResolveInfo(); resolve.activityInfo=new ActivityInfo();
        resolve.activityInfo.packageName=ZeppRefresh.PACKAGE;
        resolve.activityInfo.name="com.xiaomi.hm.health.activity.StartUpActivity";
        resolve.activityInfo.applicationInfo=new ApplicationInfo();
        resolve.activityInfo.applicationInfo.packageName=ZeppRefresh.PACKAGE;
        shadowOf(app.getPackageManager()).addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER).setPackage(ZeppRefresh.PACKAGE),resolve);
        refresh=new ZeppRefresh(app);
    }
    @Test public void handledIdsAreBoundedSoDiagnosticRefreshesCannotGrowPreferencesForever() {
        for(int i=0;i<300;i++)refresh.confirmed("diag-"+i);
        var prefs=app.getSharedPreferences("zepp_refresh",0);
        assertTrue(prefs.getBoolean("handled_diag-299",false));
        assertFalse("Oldest handled ids are retired",prefs.getBoolean("handled_diag-0",false));
        int count=0;
        for(String key:prefs.getAll().keySet())if(key.startsWith("handled_")&&!key.equals("handled_order"))count++;
        assertTrue("Handled id journal stays bounded",count<=256);
    }
    @Test public void opensOnceAndNeverSendsHomeEvenAfterRetriesAndTimePasses() {
        refresh.confirmed("meal-a"); shadowOf(Looper.getMainLooper()).idle();
        Intent launch=shadowOf(app).getNextStartedActivity();
        assertNotNull(launch); assertEquals(ZeppRefresh.PACKAGE,launch.getComponent().getPackageName());
        refresh.confirmed("meal-a"); shadowOf(Looper.getMainLooper()).idle();
        assertNull(shadowOf(app).getNextStartedActivity());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2));
        assertNull(shadowOf(app).getNextStartedActivity());
    }
    @Test public void lockedSaveAttemptsImmediatelyWithoutUnlockingOrLaunchingAgainLater() {
        shadowOf(app.getSystemService(KeyguardManager.class)).setKeyguardLocked(true);
        refresh.confirmed("meal-b"); shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(shadowOf(app).getNextStartedActivity());
        assertTrue(app.getSystemService(KeyguardManager.class).isKeyguardLocked());
        shadowOf(app.getSystemService(KeyguardManager.class)).setKeyguardLocked(false);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2));
        assertNull(shadowOf(app).getNextStartedActivity());
    }
    @Test public void grantingPermissionLaterDoesNotLaunchAnOldRequest() {
        ShadowSettings.setCanDrawOverlays(false);
        refresh.confirmed("meal-c"); shadowOf(Looper.getMainLooper()).idle();
        assertNull(shadowOf(app).getNextStartedActivity());
        ShadowSettings.setCanDrawOverlays(true);
        refresh=new ZeppRefresh(app);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2));
        assertNull(shadowOf(app).getNextStartedActivity());
    }
    @Test public void oldPendingRequestsAreDiscardedOnUpgrade() {
        app.getSharedPreferences("zepp_refresh",0).edit().putString("pending","old-meal").commit();
        refresh=new ZeppRefresh(app);
        assertFalse(app.getSharedPreferences("zepp_refresh",0).contains("pending"));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2));
        assertNull(shadowOf(app).getNextStartedActivity());
    }
    @Test public void lockingDuringOpenDoesNotSendHomeOverLockScreen() {
        refresh.confirmed("meal-d"); shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(shadowOf(app).getNextStartedActivity());
        shadowOf(app.getSystemService(KeyguardManager.class)).setKeyguardLocked(true);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2));
        assertNull(shadowOf(app).getNextStartedActivity());
    }
    @Test public void minimizesBehindLockScreenAfterTenSecondsWithoutUnlocking() {
        shadowOf(app.getSystemService(KeyguardManager.class)).setKeyguardLocked(true);
        refresh.confirmed("meal-e");shadowOf(Looper.getMainLooper()).idle();
        assertEquals(ZeppRefresh.PACKAGE,shadowOf(app).getNextStartedActivity().getComponent().getPackageName());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(9));
        assertNull(shadowOf(app).getNextStartedActivity());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        Intent home=shadowOf(app).getNextStartedActivity();
        assertNotNull(home);assertTrue(home.hasCategory(Intent.CATEGORY_HOME));
        assertTrue(app.getSystemService(KeyguardManager.class).isKeyguardLocked());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2));
        assertNull(shadowOf(app).getNextStartedActivity());
    }
    @Test public void closelySpacedSavesDoNotLeaveMultipleHomeTimers() {
        shadowOf(app.getSystemService(KeyguardManager.class)).setKeyguardLocked(true);
        refresh.confirmed("meal-f");shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(shadowOf(app).getNextStartedActivity());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5));
        refresh.confirmed("meal-g");shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(shadowOf(app).getNextStartedActivity());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5));
        assertNull(shadowOf(app).getNextStartedActivity());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5));
        assertTrue(shadowOf(app).getNextStartedActivity().hasCategory(Intent.CATEGORY_HOME));
        assertNull(shadowOf(app).getNextStartedActivity());
    }
}
