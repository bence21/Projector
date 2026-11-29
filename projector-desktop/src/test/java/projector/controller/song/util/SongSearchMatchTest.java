package projector.controller.song.util;

import org.junit.Assert;
import org.junit.Test;

public class SongSearchMatchTest {

    @Test
    public void hasVisibleFoundAtVerse_rejectsBlankAndNewlineOnly() {
        Assert.assertFalse(SongSearchMatch.hasVisibleFoundAtVerse(null));
        Assert.assertFalse(SongSearchMatch.hasVisibleFoundAtVerse(""));
        Assert.assertFalse(SongSearchMatch.hasVisibleFoundAtVerse("   "));
        Assert.assertFalse(SongSearchMatch.hasVisibleFoundAtVerse("\n"));
        Assert.assertFalse(SongSearchMatch.hasVisibleFoundAtVerse("\n  \n"));
        Assert.assertTrue(SongSearchMatch.hasVisibleFoundAtVerse("\nViruló réteken át..."));
        Assert.assertTrue(SongSearchMatch.hasVisibleFoundAtVerse("snippet"));
    }

    @Test
    public void verseMatchSnippet_omitsBlankLyricSoListHasNoEmptyGap() {
        Assert.assertEquals("", SongSearchMatch.verseMatchSnippet(null));
        Assert.assertEquals("", SongSearchMatch.verseMatchSnippet(""));
        Assert.assertEquals("", SongSearchMatch.verseMatchSnippet("\n\n"));
        Assert.assertEquals("\nShort lyric", SongSearchMatch.verseMatchSnippet("Short lyric"));
        Assert.assertEquals(
                "\nViruló réteken át, hűs forrás felé",
                SongSearchMatch.verseMatchSnippet("Viruló réteken át, hűs forrás felé"));
        String longText = "abcdefghijklmnopqrstuvwxyz0123456789EXTRA";
        Assert.assertEquals("\nabcdefghijklmnopqrstuvwxyz012345678...", SongSearchMatch.verseMatchSnippet(longText));
    }
}
