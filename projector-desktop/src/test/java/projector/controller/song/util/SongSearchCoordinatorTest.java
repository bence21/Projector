package projector.controller.song.util;

import org.junit.Assert;
import org.junit.Test;

public class SongSearchCoordinatorTest {

    @Test
    public void beginSearch_cancelsPreviousGenerationWithoutInterruptingCaller() {
        SongSearchCoordinator coordinator = new SongSearchCoordinator();
        int first = coordinator.beginSearch();
        Assert.assertFalse(coordinator.isCancelled(first));

        // Clear any leftover interrupt flag from other tests.
        //noinspection ResultOfMethodCallIgnored
        Thread.interrupted();
        int second = coordinator.beginSearch();

        Assert.assertTrue("Previous generation must stop at the next song-loop check", coordinator.isCancelled(first));
        Assert.assertFalse(coordinator.isCancelled(second));
        Assert.assertFalse(
                "Cooperative cancel must not interrupt the caller (avoids ClosedByInterruptException on H2)",
                Thread.interrupted());
    }
}
