package se.farmfield.healthbridge;

import androidx.work.NetworkType;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

/** The local workbook sync must keep running offline; Zepp Cloud degrades gracefully by itself. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
public class LocalWorkerPolicyTest {
    @Test public void periodicLocalSyncHasNoNetworkConstraint() {
        var constraints = HealthExportWorker.constraints();
        assertNotNull(constraints);
        assertEquals(NetworkType.NOT_REQUIRED, constraints.getRequiredNetworkType());
    }
}
