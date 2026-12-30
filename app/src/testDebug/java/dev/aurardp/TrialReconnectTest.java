package dev.aurardp;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import java.io.File;
import java.nio.file.Files;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36)
public class TrialReconnectTest {
    @Test public void requiresFreshMatchingOneUseMarker() throws Exception {
        Context context=RuntimeEnvironment.getApplication();
        ApplicationInfo info=context.getApplicationInfo();
        int original=info.flags;
        File file=new File(context.getFilesDir(),"stream-trial.once");
        byte[] target="desk".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        try {
            info.flags |= ApplicationInfo.FLAG_DEBUGGABLE;
            assertFalse(TrialReconnect.requested(context,"desk"));
            Files.write(file.toPath(),target);
            assertFalse(TrialReconnect.requested(context,"other"));
            assertFalse(file.exists());
            Files.write(file.toPath(),target);
            assertTrue(file.setLastModified(System.currentTimeMillis()-60000));
            assertFalse(TrialReconnect.requested(context,"desk"));
            Files.write(file.toPath(),target);
            assertTrue(TrialReconnect.requested(context,"DESK"));
            assertFalse(TrialReconnect.requested(context,"desk"));
        } finally {
            info.flags=original;
            Files.deleteIfExists(file.toPath());
        }
    }
}
