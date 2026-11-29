package projector.controller.song;

import com.j256.ormlite.dao.ForeignCollection;
import javafx.application.Platform;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ListView;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import projector.BaseTest;
import projector.application.Settings;
import projector.controller.MyController;
import projector.controller.song.util.SearchedSong;
import projector.model.Language;
import projector.model.Song;
import projector.model.SongVerse;
import projector.service.LanguageService;
import projector.service.ServiceManager;
import projector.service.SongService;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.channels.ClosedChannelException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * TestFX e2e for CU-123qmzr3mqv: song search-in-text must not crash when lazy
 * SongVerse load fails with ClosedChannelException (projector.log stack through
 * SongController.findInSongMatch → Song.getVerses).
 */
public class SongControllerSearchClosedChannelTest extends BaseTest {

    private static final String SONG_TITLE = "Lazy Search Crash Song";
    private static final String VERSE_MARKER = "zzclosedchannellricmarker";

    private RecordingAppender recordingAppender;
    private Logger songControllerLogger;

    @Before
    public void setUp() {
        createLanguageWithSong();
        final TabPane tabPane = find("#tabPane");
        Platform.runLater(() -> tabPane.getSelectionModel().select(2));
        sleep(1000);
        refreshSongList();
        attachLogRecorder();
    }

    @After
    public void tearDown() {
        detachLogRecorder();
    }

    @Test
    public void searchInText_whenLazyVerseLoadHitsClosedChannel_doesNotSpamError() throws Exception {
        installClosedChannelLazyVersesOnListedSongs();

        CheckBox searchInTextCheckBox = find("#searchInTextCheckBox");
        interact(searchInTextCheckBox::fire);
        Assert.assertTrue("Search in text must be enabled for findInSongMatch", searchInTextCheckBox.isSelected());

        TextField searchTextField = find("#searchTextField");
        clickOn("#searchTextField");
        write(VERSE_MARKER);

        waitForSearchAttemptToFinish();

        List<String> errors = recordingAppender.errorMessages();
        boolean closedChannelSpam = errors.stream().anyMatch(SongControllerSearchClosedChannelTest::isClosedChannelLazyLoadError);
        Assert.assertFalse(
                "Song search must not log ClosedChannelException / lazy SongVerse iterator failures. Errors: " + errors,
                closedChannelSpam);
    }

    private void createLanguageWithSong() {
        LanguageService languageService = ServiceManager.getLanguageService();
        languageService.delete(languageService.findAll());
        Settings.getInstance().setSongSelectedLanguage(null);

        Language language = new Language();
        language.setUuid(UUID.randomUUID().toString());
        language.setEnglishName("Test");
        language.setNativeName("Just testing");
        language.setSelected(true);
        languageService.create(language);
        Language persistedLanguage = languageService.findByUuid(language.getUuid());

        Song song = new Song();
        song.setTitle(SONG_TITLE);
        SongVerse verse = new SongVerse();
        verse.setText(VERSE_MARKER);
        song.setVerses(List.of(verse));
        song.setLanguage(persistedLanguage);
        SongService songService = ServiceManager.getSongService();
        songService.create(song);

        Settings.getInstance().setSongSelectedLanguage(languageService.findByUuid(language.getUuid()));
    }

    private void refreshSongList() {
        TextField searchTextField = find("#searchTextField");
        interact(() -> {
            NewSongController.resetGlobalRootForTesting();
            SongController songController = MyController.getInstance().getSongController();
            songController.initializeSongs();
            searchTextField.setText("");
        });
        waitForSongListToStabilize();
    }

    private void waitForSongListToStabilize() {
        for (int attempt = 0; attempt < 100; attempt++) {
            ListView<SearchedSong> listView = find("#searchedSongListView");
            if (!listView.getItems().isEmpty()) {
                sleep(150);
                return;
            }
            sleep(100);
        }
        Assert.fail("Song list did not load");
    }

    private void waitForSearchAttemptToFinish() {
        // Background search thread either finishes or logs the ClosedChannelException.
        sleep(1500);
    }

    private void installClosedChannelLazyVersesOnListedSongs() throws Exception {
        ListView<SearchedSong> listView = find("#searchedSongListView");
        List<Song> songs = new ArrayList<>();
        for (SearchedSong searchedSong : listView.getItems()) {
            songs.add(searchedSong.getSong());
        }
        Assert.assertFalse("Need at least one song in the search list", songs.isEmpty());
        for (Song song : songs) {
            setField(song, "verses", null);
            setField(song, "songVerseForeignCollection", throwingLazyVerseCollection());
        }
    }

    private static void setField(Song song, String name, Object value) throws Exception {
        Field field = Song.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(song, value);
    }

    @SuppressWarnings("unchecked")
    private static ForeignCollection<SongVerse> throwingLazyVerseCollection() {
        return (ForeignCollection<SongVerse>) Proxy.newProxyInstance(
                ForeignCollection.class.getClassLoader(),
                new Class<?>[]{ForeignCollection.class},
                (proxy, method, args) -> {
                    throw closedChannelLazyIteratorFailure();
                });
    }

    private static RuntimeException closedChannelLazyIteratorFailure() {
        ClosedChannelException closed = new ClosedChannelException();
        SQLException jdbc = new SQLException("Reading from nio:projector.mv.db failed; file length -1", closed);
        return new IllegalStateException("Could not build lazy iterator for class projector.model.SongVerse", jdbc);
    }

    private static boolean isClosedChannelLazyLoadError(String message) {
        if (message == null) {
            return false;
        }
        return message.contains("Could not build lazy iterator")
                || message.contains("ClosedChannelException")
                || message.contains("file length -1");
    }

    private void attachLogRecorder() {
        songControllerLogger = (Logger) LogManager.getLogger(SongController.class);
        recordingAppender = new RecordingAppender("song-search-closed-channel");
        recordingAppender.start();
        songControllerLogger.addAppender(recordingAppender);
        songControllerLogger.setLevel(Level.ERROR);
    }

    private void detachLogRecorder() {
        if (songControllerLogger != null && recordingAppender != null) {
            songControllerLogger.removeAppender(recordingAppender);
            recordingAppender.stop();
        }
    }

    private static final class RecordingAppender extends AbstractAppender {
        private final CopyOnWriteArrayList<String> errorMessages = new CopyOnWriteArrayList<>();

        private RecordingAppender(String name) {
            super(name, null, null, true, Property.EMPTY_ARRAY);
        }

        @Override
        public void append(LogEvent event) {
            if (event.getLevel().isMoreSpecificThan(Level.ERROR)) {
                Throwable thrown = event.getThrown();
                StringBuilder text = new StringBuilder();
                if (event.getMessage() != null) {
                    text.append(event.getMessage().getFormattedMessage());
                }
                while (thrown != null) {
                    text.append('\n').append(thrown);
                    thrown = thrown.getCause();
                }
                errorMessages.add(text.toString());
            }
        }

        private List<String> errorMessages() {
            return List.copyOf(errorMessages);
        }
    }
}
