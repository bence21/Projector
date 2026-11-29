package projector.controller.song.util;

/**
 * Helpers for search-in-text verse snippets shown under song titles.
 */
public final class SongSearchMatch {

    private static final int SNIPPET_MAX_CHARS = 35;

    private SongSearchMatch() {
    }

    /**
     * True when the list cell should render a green found-at-verse line.
     * Blank / newline-only values must not reserve vertical space.
     */
    public static boolean hasVisibleFoundAtVerse(String foundAtVerse) {
        return foundAtVerse != null && !foundAtVerse.isBlank();
    }

    /**
     * Builds the list-cell snippet for a verse hit, including a leading newline.
     * Returns empty string when there is no visible lyric text (avoids a blank gap).
     */
    public static String verseMatchSnippet(String verseText) {
        if (verseText == null || verseText.isBlank()) {
            return "";
        }
        String singleLine = verseText.replace('\n', ' ').replace('\r', ' ').trim();
        if (singleLine.isEmpty()) {
            return "";
        }
        if (singleLine.length() > SNIPPET_MAX_CHARS) {
            return "\n" + singleLine.substring(0, SNIPPET_MAX_CHARS) + "...";
        }
        return "\n" + singleLine;
    }
}
