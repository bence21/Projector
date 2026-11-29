package projector.utils;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ProcessUtilTest {

    @Test
    public void launcherParentBelongsToThisLaunch() {
        assertTrue(ProcessUtil.isSameLaunch("10", 11L, 10L));
        assertTrue(ProcessUtil.isSameLaunch("11", 11L, 10L));
    }

    @Test
    public void anotherProjectorIsNotThisLaunch() {
        assertFalse(ProcessUtil.isSameLaunch("12", 11L, 10L));
    }

    @Test
    public void unknownParentStillKeepsTheCurrentProcess() {
        assertTrue(ProcessUtil.isSameLaunch("11", 11L, -1L));
        assertFalse(ProcessUtil.isSameLaunch("12", 11L, -1L));
    }
}
