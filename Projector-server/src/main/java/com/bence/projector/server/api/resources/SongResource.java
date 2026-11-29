package com.bence.projector.server.api.resources;

import com.bence.projector.common.dto.BooleanResponse;
import com.bence.projector.common.dto.InReviewSongFilterCountsDTO;
import com.bence.projector.common.dto.LoginSongDTO;
import com.bence.projector.common.dto.PageResponse;
import com.bence.projector.common.dto.SongDTO;
import com.bence.projector.common.dto.SongFavouritesDTO;
import com.bence.projector.common.dto.SongTitleDTO;
import com.bence.projector.common.dto.SongViewsDTO;
import com.bence.projector.common.dto.SongWordValidationResult;
import com.bence.projector.server.api.assembler.SongAssembler;
import com.bence.projector.server.api.assembler.SongTitleAssembler;
import com.bence.projector.server.api.resources.util.UserPrincipalUtil;
import com.bence.projector.server.backend.model.Language;
import com.bence.projector.server.backend.model.NotificationByLanguage;
import com.bence.projector.server.backend.model.Role;
import com.bence.projector.server.backend.model.Song;
import com.bence.projector.server.backend.model.Suggestion;
import com.bence.projector.server.backend.model.User;
import com.bence.projector.server.backend.repository.SongLinkRepository;
import com.bence.projector.server.backend.repository.SongRepository;
import com.bence.projector.server.backend.service.LanguageService;
import com.bence.projector.server.backend.service.ServiceException;
import com.bence.projector.server.backend.service.SongCollectionElementService;
import com.bence.projector.server.backend.service.inreview.InReviewSongQuery;
import com.bence.projector.server.backend.service.inreview.InReviewSongQueryService;
import com.bence.projector.server.backend.service.SongCollectionService;
import com.bence.projector.server.backend.service.SongLinkService;
import com.bence.projector.server.backend.service.SongPublicScope;
import com.bence.projector.server.backend.service.SongService;
import com.bence.projector.server.backend.service.SongWordValidationService;
import com.bence.projector.server.backend.service.StatisticsService;
import com.bence.projector.server.backend.service.SuggestionService;
import com.bence.projector.server.backend.service.UserService;
import com.bence.projector.server.mailsending.MailSenderService;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import javax.transaction.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;

import static com.bence.projector.server.api.resources.StatisticsResource.saveStatistics;
import static com.bence.projector.server.api.resources.UserPropertiesResource.getUserFromPrincipalAndUserService;
import static com.bence.projector.server.mailsending.MailSenderService.getDateFormatted2;
import static com.bence.projector.server.utils.SetLanguages.getLanguageWords;
import static com.bence.projector.server.utils.SetLanguages.setLanguagesForUnknown;
import static com.bence.projector.server.utils.SongModerationUtil.markSongForReviewQueue;
import static com.bence.projector.server.utils.SongUtil.markSimilarSongsAndSet;

@RestController
public class SongResource {

    /**
     * Only the SPA sends header {@code X-Projector-Web-Song-Create}; native apps send nothing, so their uploads use the
     * review queue for activated users. Requests without this marker are never treated as web uploads.
     */
    private static final String WEB_SONG_CREATE_HEADER = "X-Projector-Web-Song-Create";

    private final SongRepository songRepository;
    private final SongService songService;
    private final SongAssembler songAssembler;
    private final SongTitleAssembler songTitleAssembler;
    private final StatisticsService statisticsService;
    private final UserService userService;
    private final LanguageService languageService;
    private final MailSenderService mailSenderService;
    private final SongCollectionService songCollectionService;
    private final SongLinkRepository songLinkRepository;
    private final SongLinkService songLinkService;
    private final SongCollectionElementService songCollectionElementService;
    private final SuggestionService suggestionService;
    private final SongWordValidationService songWordValidationService;
    private final InReviewSongQueryService inReviewSongQueryService;
    private PasswordEncoder passwordEncoder;

    @Autowired
    public SongResource(SongRepository songRepository,
                        SongService songService,
                        SongAssembler songAssembler,
                        SongTitleAssembler songTitleAssembler,
                        StatisticsService statisticsService,
                        UserService userService,
                        LanguageService languageService,
                        MailSenderService mailSenderService,
                        SuggestionService suggestionService,
                        SongCollectionService songCollectionService,
                        SongLinkRepository songLinkRepository,
                        SongLinkService songLinkService,
                        SongCollectionElementService songCollectionElementService,
                        SongWordValidationService songWordValidationService,
                        InReviewSongQueryService inReviewSongQueryService
    ) {
        this.songRepository = songRepository;
        this.songService = songService;
        this.songAssembler = songAssembler;
        this.songTitleAssembler = songTitleAssembler;
        this.statisticsService = statisticsService;
        this.userService = userService;
        this.languageService = languageService;
        this.mailSenderService = mailSenderService;
        this.songCollectionService = songCollectionService;
        this.songLinkRepository = songLinkRepository;
        this.songLinkService = songLinkService;
        this.songCollectionElementService = songCollectionElementService;
        this.suggestionService = suggestionService;
        this.songWordValidationService = songWordValidationService;
        this.inReviewSongQueryService = inReviewSongQueryService;
    }

    private static boolean isWebClientSongCreate(HttpServletRequest request) {
        String v = request.getHeader(WEB_SONG_CREATE_HEADER);
        if (v == null || v.isBlank()) {
            return false;
        }
        v = v.trim();
        return "1".equals(v) || "true".equalsIgnoreCase(v) || "yes".equalsIgnoreCase(v);
    }

    static boolean hasReviewerRoleForSong(User user, Song song) {
        if ((song == null) || (user == null)) {
            return false;
        }
        if (user.getRole().equals(Role.ROLE_ADMIN)) {
            return true;
        }
        if (user.getEmail().equals(song.getCreatedByEmail()) && userIsActivatedOrSongIsRecentlyCreated(user, song)) {
            return true;
        }
        return user.hasReviewLanguage(song.getLanguage());
    }

    private static boolean userIsActivatedOrSongIsRecentlyCreated(User user, Song song) {
        if (user.isActivated()) {
            return true;
        }
        if (song.isPublic()) {
            return false; // it was reviewed already. User can't change after that.
        }
        Date now = new Date();
        Date beforeOneWeak = new Date(now.getTime() - 1000 * 60 * 60 * 24 * 7);
        return song.getCreatedDate().after(beforeOneWeak);
    }

    public static void createBackUpSong(Song song, SongService songService) {
        Song backUpSong = createBackUpSongWithoutSave(song);
        songService.persistBackUpSnapshot(backUpSong);
    }

    public static Song createBackUpSongWithoutSave(Song song) {
        Song backUpSong = new Song(song);
        backUpSong.setIsBackUp(true);
        song.setBackUp(backUpSong);
        return backUpSong;
    }

    @RequestMapping(method = RequestMethod.GET, value = "/api/songs")
    public List<SongDTO> findAll(HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        final List<Song> all = songService.findAll();
        return songAssembler.createDtoList(all);
    }

    @RequestMapping(method = RequestMethod.GET, value = "/api/songs/language/{languageId}")
    public List<SongDTO> findAll(@PathVariable("languageId") String languageId, HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        final List<Song> all = songService.findAllByLanguage(languageId);
        return songAssembler.createDtoList(all);
    }

    @RequestMapping(method = RequestMethod.GET, value = "/api/songs/language/{languageId}/modifiedDate/{lastModifiedDate}")
    public List<SongDTO> findAll(@PathVariable("languageId") String languageId,
                                 @PathVariable("lastModifiedDate") Long lastModifiedDate,
                                 HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        final List<Song> all = songService.findAllByLanguageAndModifiedDate(languageId, new Date(lastModifiedDate));
        return songAssembler.createDtoList(all);
    }

    @RequestMapping(method = RequestMethod.GET, value = "/api/songsAfterModifiedDate/{lastModifiedDate}")
    public List<SongDTO> getAllSongsAfterModifiedDate(@PathVariable Long lastModifiedDate, HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        final List<Song> songs = songService.findAllAfterModifiedDate(new Date(lastModifiedDate));
        return songAssembler.createDtoList(songs);
    }

    @RequestMapping(method = RequestMethod.GET, value = "/api/songTitles")
    public List<SongTitleDTO> getAllSongTitles(HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        final List<Song> songs = songService.findAll();
        return songTitleAssembler.createDtoList(songs);
    }

    @RequestMapping(method = RequestMethod.GET, value = "/api/songTitlesAfterModifiedDate/{lastModifiedDate}")
    public List<SongTitleDTO> getAllSongTitlesAfterModifiedDate(@PathVariable Long lastModifiedDate, HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        final List<Song> songs = songService.findAllAfterModifiedDate(new Date(lastModifiedDate));
        return songTitleAssembler.createDtoList(songs);
    }

    @RequestMapping(method = RequestMethod.GET, value = "/api/songTitlesAfterModifiedDate/{lastModifiedDate}/language/{languageId}")
    public List<SongTitleDTO> getAllSongTitlesAfterModifiedDate(@PathVariable Long lastModifiedDate, HttpServletRequest httpServletRequest, @PathVariable("languageId") String languageId) {
        saveStatistics(httpServletRequest, statisticsService);
        List<Song> songs = songService.findAllByLanguageAndModifiedDate(languageId, new Date(lastModifiedDate));
        return songTitleAssembler.createDtoList(songs);
    }

    @RequestMapping(method = RequestMethod.GET, value = "/user/api/songTitles/language/{languageId}")
    public ResponseEntity<Object> getAllSongTitlesByMyUploads(Principal principal, HttpServletRequest httpServletRequest, @PathVariable("languageId") String languageId) {
        saveStatistics(httpServletRequest, statisticsService);
        User user = UserPrincipalUtil.getUserFromPrincipalAndUserService(principal, userService);
        if (user == null) {
            return new ResponseEntity<>(HttpStatus.UNAUTHORIZED);
        }
        List<Song> songs = songService.findAllByLanguageAndUser(languageId, user);
        return new ResponseEntity<>(songTitleAssembler.createDtoList(songs), HttpStatus.ACCEPTED);
    }

    @RequestMapping(method = RequestMethod.GET, value = "/api/songTitlesInReview/language/{languageId}")
    public ResponseEntity<Object> getAllSongTitlesInReview(HttpServletRequest httpServletRequest, @PathVariable("languageId") String languageId, @RequestParam(required = false) Boolean myUploads, Principal principal) {
        saveStatistics(httpServletRequest, statisticsService);
        Language language = languageService.findOneByUuid(languageId);
        List<Song> all = songService.findAllInReviewByLanguage(language);
        if (myUploads != null && myUploads) {
            User user = UserPrincipalUtil.getUserFromPrincipalAndUserService(principal, userService);
            if (user != null) {
                all = songService.filterSongsByCreatedEmail(all, user.getEmail());
            } else {
                return new ResponseEntity<>(HttpStatus.UNAUTHORIZED);
            }
        }
        return new ResponseEntity<>(songTitleAssembler.createDtoList(all), HttpStatus.ACCEPTED);
    }

    @RequestMapping(method = RequestMethod.GET, value = "/api/songTitlesInReview/language/{languageId}/page")
    public ResponseEntity<Object> getSongTitlesInReviewPage(HttpServletRequest httpServletRequest,
                                                            @PathVariable("languageId") String languageId,
                                                            @RequestParam(required = false) Boolean myUploads,
                                                            @RequestParam(required = false) Integer maxLyricChars,
                                                            @RequestParam(required = false) Boolean hasBannedOrRejected,
                                                            @RequestParam(required = false) String search,
                                                            @RequestParam(required = false) String sort,
                                                            @RequestParam(required = false, defaultValue = "0") int page,
                                                            @RequestParam(required = false, defaultValue = "10") int size,
                                                            Principal principal) {
        saveStatistics(httpServletRequest, statisticsService);
        ResponseEntity<Object> unauthorized = unauthorizedIfMyUploadsWithoutUser(myUploads, principal);
        if (unauthorized != null) {
            return unauthorized;
        }
        InReviewSongQuery query = buildInReviewQuery(languageId, myUploads, principal, maxLyricChars,
                hasBannedOrRejected, search, sort, page, size);
        PageResponse<SongTitleDTO> response = inReviewSongQueryService.page(query);
        return new ResponseEntity<>(response, HttpStatus.OK);
    }

    @RequestMapping(method = RequestMethod.GET, value = "/api/songTitlesInReview/language/{languageId}/filterCounts")
    public ResponseEntity<Object> getSongTitlesInReviewFilterCounts(HttpServletRequest httpServletRequest,
                                                                    @PathVariable("languageId") String languageId,
                                                                    @RequestParam(required = false) Boolean myUploads,
                                                                    Principal principal) {
        saveStatistics(httpServletRequest, statisticsService);
        ResponseEntity<Object> unauthorized = unauthorizedIfMyUploadsWithoutUser(myUploads, principal);
        if (unauthorized != null) {
            return unauthorized;
        }
        Language language = languageService.findOneByUuid(languageId);
        InReviewSongFilterCountsDTO counts = inReviewSongQueryService.counts(language, myUploadsEmail(myUploads, principal));
        return new ResponseEntity<>(counts, HttpStatus.OK);
    }

    @RequestMapping(method = RequestMethod.GET, value = "/api/songTitlesInReview/language/{languageId}/export.csv")
    public ResponseEntity<Object> exportSongTitlesInReviewCsv(HttpServletRequest httpServletRequest,
                                                              @PathVariable("languageId") String languageId,
                                                              @RequestParam(required = false) Boolean myUploads,
                                                              @RequestParam(required = false) Integer maxLyricChars,
                                                              @RequestParam(required = false) Boolean hasBannedOrRejected,
                                                              @RequestParam(required = false) String search,
                                                              @RequestParam(required = false) String sort,
                                                              Principal principal) {
        saveStatistics(httpServletRequest, statisticsService);
        ResponseEntity<Object> unauthorized = unauthorizedIfMyUploadsWithoutUser(myUploads, principal);
        if (unauthorized != null) {
            return unauthorized;
        }
        InReviewSongQuery query = buildInReviewQuery(languageId, myUploads, principal, maxLyricChars,
                hasBannedOrRejected, search, sort, 0, InReviewSongQuery.MAX_PAGE_SIZE);
        String csv = inReviewSongQueryService.exportCsv(query);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("text", "csv", StandardCharsets.UTF_8));
        headers.set(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"in-review-songs.csv\"");
        return new ResponseEntity<>(csv.getBytes(StandardCharsets.UTF_8), headers, HttpStatus.OK);
    }

    private ResponseEntity<Object> unauthorizedIfMyUploadsWithoutUser(Boolean myUploads, Principal principal) {
        if (myUploads != null && myUploads && myUploadsEmail(true, principal) == null) {
            return new ResponseEntity<>(HttpStatus.UNAUTHORIZED);
        }
        return null;
    }

    private String myUploadsEmail(Boolean myUploads, Principal principal) {
        if (myUploads == null || !myUploads) {
            return null;
        }
        User user = UserPrincipalUtil.getUserFromPrincipalAndUserService(principal, userService);
        return user == null ? null : user.getEmail();
    }

    private InReviewSongQuery buildInReviewQuery(String languageId,
                                                 Boolean myUploads,
                                                 Principal principal,
                                                 Integer maxLyricChars,
                                                 Boolean hasBannedOrRejected,
                                                 String search,
                                                 String sort,
                                                 int page,
                                                 int size) {
        Language language = languageService.findOneByUuid(languageId);
        return new InReviewSongQuery(
                language,
                myUploadsEmail(myUploads, principal),
                maxLyricChars,
                Boolean.TRUE.equals(hasBannedOrRejected),
                search,
                sort,
                page,
                size
        );
    }

    @RequestMapping(method = RequestMethod.GET, value = "/api/songViews/language/{language}")
    public List<SongViewsDTO> getSongViewsByLanguage(HttpServletRequest httpServletRequest, @PathVariable("language") String languageId) {
        saveStatistics(httpServletRequest, statisticsService);
        List<Song> songs = songService.findAllByLanguageContainingViews(languageId);
        List<SongViewsDTO> songViewsDTOS = new ArrayList<>(songs.size());
        for (Song song : songs) {
            SongViewsDTO dto = new SongViewsDTO();
            dto.setUuid(song.getUuid());
            dto.setViews(song.getViews());
            songViewsDTOS.add(dto);
        }
        return songViewsDTOS;
    }

    @RequestMapping(method = RequestMethod.GET, value = "/api/songFavourites/language/{language}")
    public List<SongFavouritesDTO> getSongFavouritesByLanguage(HttpServletRequest httpServletRequest, @PathVariable("language") String languageId) {
        saveStatistics(httpServletRequest, statisticsService);
        List<Song> songs = songService.findAllByLanguageContainingFavourites(languageId);
        List<SongFavouritesDTO> songFavouritesDTOS = new ArrayList<>(songs.size());
        for (Song song : songs) {
            SongFavouritesDTO dto = new SongFavouritesDTO();
            dto.setUuid(song.getUuid());
            dto.setFavourites(song.getViews());
            songFavouritesDTOS.add(dto);
        }
        return songFavouritesDTOS;
    }

    @RequestMapping(method = RequestMethod.GET, value = "/api/song")
    public SongDTO getSongByTitle(@RequestParam String title, HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        final List<Song> songs = songService.findAllSongsLazy();
        for (Song song : songs) {
            if (song.getTitle().equals(title)) {
                return songAssembler.createDto(song);
            }
        }
        return new SongDTO();
    }

    @RequestMapping(method = RequestMethod.GET, value = "/api/song/{songId}")
    public SongDTO getSong(@PathVariable final String songId, HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        final Song song = songRepository.findOneByUuid(songId);
        return songAssembler.createDto(song);
    }

    @RequestMapping(method = RequestMethod.DELETE, value = "/admin/api/song/delete/{songId}")
    public SongDTO deleteSong(@PathVariable final String songId, HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        final Song song = songRepository.findOneByUuid(songId);
        song.setDeleted(true);
        song.setModifiedDate(new Date());
        songService.save(song);
        return songAssembler.createDto(song);
    }

    @RequestMapping(method = RequestMethod.DELETE, value = "/reviewer/api/song/delete/{songId}")
    public ResponseEntity<Object> deleteSongByReviewer(Principal principal, @PathVariable final String songId, HttpServletRequest httpServletRequest) {
        return deleteSongByUser(principal, songId, httpServletRequest);
    }

    @RequestMapping(method = RequestMethod.DELETE, value = "/user/api/song/delete/{songId}")
    public ResponseEntity<Object> deleteSongByUserApi(Principal principal, @PathVariable final String songId, HttpServletRequest httpServletRequest) {
        return deleteSongByUser(principal, songId, httpServletRequest);
    }

    private ResponseEntity<Object> deleteSongByUser(Principal principal, String songId, HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        if (principal != null) {
            String email = principal.getName();
            User user = userService.findByEmail(email);
            if (user != null) {
                final Song song = songRepository.findOneByUuid(songId);
                if (!hasReviewerRoleForSong(user, song)) {
                    return new ResponseEntity<>(HttpStatus.PRECONDITION_FAILED);
                }
                song.setDeleted(true);
                song.setModifiedDate(new Date());
                song.setLastModifiedBy(user);
                songService.save(song);
                return new ResponseEntity<>(songAssembler.createDto(song), HttpStatus.ACCEPTED);
            }
        }
        return new ResponseEntity<>(HttpStatus.PRECONDITION_FAILED);
    }

    @RequestMapping(method = RequestMethod.DELETE, value = "/admin/api/song/erase/{songId}")
    public ResponseEntity<Object> eraseSong(@PathVariable final String songId, HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        final Song song = songRepository.findOneByUuid(songId);
        if (song == null) {
            return null;
        }
        if (song.isDeleted()) {
            songService.deleteByUuid(songId);
        }
        return new ResponseEntity<>("{}", HttpStatus.ACCEPTED);
    }

    @RequestMapping(method = RequestMethod.DELETE, value = "/reviewer/api/song/erase/{songId}")
    public ResponseEntity<Object> eraseSongByReviewer(Principal principal, @PathVariable final String songId, HttpServletRequest httpServletRequest) {
        return eraseSongByUser(principal, songId, httpServletRequest);
    }

    @RequestMapping(method = RequestMethod.DELETE, value = "/user/api/song/erase/{songId}")
    public ResponseEntity<Object> eraseSongByUserApi(Principal principal, @PathVariable final String songId, HttpServletRequest httpServletRequest) {
        return eraseSongByUser(principal, songId, httpServletRequest);
    }

    private ResponseEntity<Object> eraseSongByUser(Principal principal, String songId, HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        if (principal != null) {
            String email = principal.getName();
            User user = userService.findByEmail(email);
            if (user != null) {
                Song song = songRepository.findOneByUuid(songId);
                if (hasReviewerRoleForSong(user, song)) {
                    song.setReviewerErased(true);
                    song.setModifiedDate(new Date());
                    song.setLastModifiedBy(user);
                    final Song savedSong = songService.save(song);
                    if (savedSong != null) {
                        return new ResponseEntity<>(songAssembler.createDto(song), HttpStatus.ACCEPTED);
                    }
                }
            }
        }
        return new ResponseEntity<>(HttpStatus.PRECONDITION_FAILED);
    }

    @RequestMapping(method = RequestMethod.DELETE, value = "/admin/api/song/publish/{songId}")
    public SongDTO publishSong(@PathVariable final String songId, HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        final Song song = songRepository.findOneByUuid(songId);
        song.setDeleted(false);
        song.setModifiedDate(new Date());
        songService.save(song);
        return songAssembler.createDto(song);
    }

    @RequestMapping(method = RequestMethod.POST, value = "/user/api/song")
    public ResponseEntity<Object> createSong(@RequestBody final SongDTO songDTO, HttpServletRequest httpServletRequest, Principal principal) {
        saveStatistics(httpServletRequest, statisticsService);
        User user = userService.findByEmail(principal.getName());
        if (user == null) {
            return new ResponseEntity<>("Could not create", HttpStatus.INTERNAL_SERVER_ERROR);
        }
        final Song song = songAssembler.createModel(songDTO);
        song.setCreatedByEmail(user.getEmail());
        final boolean webClientSongCreate = isWebClientSongCreate(httpServletRequest);
        if (webClientSongCreate) {
            return createSongForWeb(user, song);
        }
        return createSongForNative(songDTO, user, song);
    }

    private ResponseEntity<Object> createSongForWeb(User user, Song song) {
        if (!user.isActivated()) {
            markSongForReviewQueue(song);
        }
        final Date date = new Date();
        song.setCreatedDate(date);
        song.setModifiedDate(date);
        final Song savedSong = songService.save(song);
        if (savedSong != null) {
            Thread thread = new Thread(() -> sendEmail(song));
            thread.start();
            SongDTO dto = songAssembler.createDto(savedSong);
            updateUserWhenCreatedSong(user);
            return new ResponseEntity<>(dto, HttpStatus.ACCEPTED);
        }
        return new ResponseEntity<>("Could not create", HttpStatus.INTERNAL_SERVER_ERROR);
    }

    private ResponseEntity<Object> createSongForNative(SongDTO songDTO, User user, Song song) {
        song.setOriginalId(songDTO.getUuid());
        markSongForReviewQueue(song);
        final Date date = new Date();
        song.setCreatedDate(date);
        song.setModifiedDate(date);
        final Song savedSong;
        try {
            savedSong = songService.save(song);
        } catch (ServiceException e) {
            return new ResponseEntity<>(e.getResponseMessage(), e.getHttpStatus());
        }
        if (savedSong != null) {
            Thread thread = new Thread(() -> runNativeUploadPostSave(savedSong));
            thread.start();
            SongDTO dto = songAssembler.createDto(savedSong);
            updateUserWhenCreatedSong(user);
            return new ResponseEntity<>(dto, HttpStatus.ACCEPTED);
        }
        return new ResponseEntity<>("Could not create", HttpStatus.INTERNAL_SERVER_ERROR);
    }

    private void runNativeUploadPostSave(Song savedSong) {
        List<Song> songs = songService.findAllSongsLazy();
        boolean deleted = false;
        for (Song song1 : songs) {
            if (!savedSong.getUuid().equals(song1.getUuid()) && songService.matches(savedSong, song1)) {
                songService.deleteByUuid(savedSong.getUuid());
                deleted = true;
                break;
            }
        }
        if (!deleted) {
            sendEmail(savedSong);
        }
    }

    private void updateUserWhenCreatedSong(User user) {
        try {
            if (user.isHadUploadedSongs()) {
                return;
            }
            user.setHadUploadedSongs(true);
            user.setModifiedDate(new Date());
            userService.save(user);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void sendEmail(Song song) {
        Language language = song.getLanguage();
        List<User> reviewers = userService.findAllReviewersByLanguage(language);
        boolean was = false;
        for (User user : reviewers) {
            NotificationByLanguage notificationByLanguage = user.getNotificationByLanguage(language);
            if (notificationByLanguage != null && notificationByLanguage.isNewSongs()) {
                mailSenderService.sendEmailNewSongToUser(song, user);
                was = true;
            }
        }
        if (was) {
            mailSenderService.tryToSendAllPrevious();
        }
    }

    // @RequestMapping(method = RequestMethod.POST, value = "/api/song/upload")
    // deleted

    @RequestMapping(method = RequestMethod.GET, value = "/api/songs/upload")
    public ResponseEntity<Object> uploadedSongs(HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        final List<Song> all = songService.findAllByUploadedTrueAndDeletedTrueAndNotBackup();
        return new ResponseEntity<>(songTitleAssembler.createDtoList(all), HttpStatus.ACCEPTED);
    }

    @RequestMapping(method = RequestMethod.PUT, value = "/admin/api/song/{songId}")
    public ResponseEntity<Object> updateSongByAdmin(Principal principal, @PathVariable final String songId, @RequestBody final SongDTO songDTO, HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        if (principal != null) {
            String email = principal.getName();
            User user = userService.findByEmail(email);
            if (user != null) {
                return updateSong(songId, songDTO, user);
            }
        }
        return new ResponseEntity<>(HttpStatus.PRECONDITION_FAILED);
    }

    @RequestMapping(method = RequestMethod.PUT, value = "/reviewer/api/song/{songId}")
    public ResponseEntity<Object> updateSongByReviewer(Principal principal, @PathVariable final String songId, @RequestBody final SongDTO songDTO, HttpServletRequest httpServletRequest) {
        return updateSongByUser(principal, songId, songDTO, httpServletRequest, false);
    }

    @RequestMapping(method = RequestMethod.PUT, value = "/user/api/song/{songId}")
    public ResponseEntity<Object> updateSongByUser(Principal principal, @PathVariable final String songId, @RequestBody final SongDTO songDTO, HttpServletRequest httpServletRequest) {
        return updateSongByUser(principal, songId, songDTO, httpServletRequest, false);
    }

    private ResponseEntity<Object> updateSongByUser(Principal principal, @PathVariable final String songId, @RequestBody final SongDTO songDTO, HttpServletRequest httpServletRequest, boolean changeLanguage) {
        saveStatistics(httpServletRequest, statisticsService);
        if (principal != null) {
            String email = principal.getName();
            User user = userService.findByEmail(email);
            if (user != null) {
                Song song = songRepository.findOneByUuid(songId);
                if (hasReviewerRoleForSong(user, song)) {
                    if (!changeLanguage) {
                        songDTO.setLanguageDTO(null);
                    }
                    Date modifiedDate = song.getModifiedDate();
                    if (modifiedDate != null && modifiedDate.compareTo(songDTO.getModifiedDate()) != 0) {
                        return new ResponseEntity<>("Already modified", HttpStatus.CONFLICT);
                    }
                    songDTO.setModifiedDate(new Date());
                    createBackUpSong(song, songService);
                    song.setLastModifiedBy(user);
                    if (!user.isActivated() && song.isDeleted()) {
                        songDTO.setDeleted(true);
                    }
                    songAssembler.updateModel(song, songDTO);
                    song.setReviewerErased(false);
                    final Song savedSong = songService.save(song);
                    setSongSuggestionsReviewedForYoutubeUrl(savedSong, user);
                    if (savedSong != null) {
                        return new ResponseEntity<>(songAssembler.createDto(song), HttpStatus.ACCEPTED);
                    }
                }
                return new ResponseEntity<>("Could not update", HttpStatus.INTERNAL_SERVER_ERROR);
            }
        }
        return new ResponseEntity<>(HttpStatus.PRECONDITION_FAILED);
    }

    private void setSongSuggestionsReviewedForYoutubeUrl(Song song, User user) {
        try {
            if (song == null) {
                return;
            }
            String songYoutubeUrl = song.getYoutubeUrl();
            if (songYoutubeUrl == null) {
                return;
            }
            List<Suggestion> suggestions = suggestionService.findAllBySong(song);
            if (suggestions == null) {
                return;
            }
            for (Suggestion suggestion : suggestions) {
                String youtubeUrl = suggestion.getYoutubeUrl();
                if (!suggestion.isReviewed() && youtubeUrl != null) {
                    if (youtubeUrl.equals(songYoutubeUrl)) {
                        suggestion.setReviewed(true);
                        suggestion.setModifiedDate(new Date());
                        suggestion.setLastModifiedBy(user);
                        suggestionService.save(suggestion);
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    @RequestMapping(method = RequestMethod.PUT, value = "/reviewer/api/changeLanguageForSong/{songId}")
    public ResponseEntity<Object> changeLanguageByReviewer(Principal principal, @PathVariable final String songId, @RequestBody final SongDTO songDTO, HttpServletRequest httpServletRequest) {
        return changeLanguageByUser(principal, songId, songDTO, httpServletRequest);
    }

    @RequestMapping(method = RequestMethod.PUT, value = "/user/api/changeLanguageForSong/{songId}")
    public ResponseEntity<Object> changeLanguageByUserApi(Principal principal, @PathVariable final String songId, @RequestBody final SongDTO songDTO, HttpServletRequest httpServletRequest) {
        return changeLanguageByUser(principal, songId, songDTO, httpServletRequest);
    }

    private ResponseEntity<Object> changeLanguageByUser(Principal principal, String songId, SongDTO songDTO, HttpServletRequest httpServletRequest) {
        ResponseEntity<Object> responseEntity = updateSongByUser(principal, songId, songDTO, httpServletRequest, true);
        if (responseEntity.getStatusCode().equals(HttpStatus.ACCEPTED)) {
            Song song = songRepository.findOneByUuid(songId);
            Thread thread = new Thread(() -> sendEmail(song));
            thread.start();
        }
        return responseEntity;
    }

    @RequestMapping(method = RequestMethod.PUT, value = "/admin/api/changeLanguageForSong/{songId}")
    public ResponseEntity<Object> changeLanguageByAdmin(Principal principal, @PathVariable final String songId, @RequestBody final SongDTO songDTO, HttpServletRequest httpServletRequest) {
        return changeLanguageByReviewer(principal, songId, songDTO, httpServletRequest);
    }

    @RequestMapping(method = RequestMethod.GET, value = "/admin/removeDuplicates")
    public void removeDuplicates(HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        removeDuplicateUploadsForLanguageFilter(null);
    }

    /**
     * Same as {@link #removeDuplicates} but only considers uploaded songs in the given language.
     */
    @RequestMapping(method = RequestMethod.GET, value = "/admin/removeDuplicates/{languageId}")
    public ResponseEntity<Void> removeDuplicatesForLanguage(HttpServletRequest httpServletRequest, @PathVariable final String languageId) {
        Language language = languageService.findOneByUuid(languageId);
        if (language == null) {
            return new ResponseEntity<>(HttpStatus.NOT_FOUND);
        }
        saveStatistics(httpServletRequest, statisticsService);
        removeDuplicateUploadsForLanguageFilter(language);
        return new ResponseEntity<>(HttpStatus.OK);
    }

    private void removeDuplicateUploadsForLanguageFilter(Language languageFilter) {
        Iterable<Song> songs = songRepository.findAll();
        int exceptionCounter = 100;
        HashMap<String, Boolean> deletedMap = new HashMap<>();
        for (Song uploaded : songService.findAllByUploadedTrueAndDeletedTrueAndNotBackup()) {
            if (languageFilter != null) {
                if (uploaded.getLanguage() == null || !languageFilter.getUuid().equals(uploaded.getLanguage().getUuid())) {
                    continue;
                }
            }
            for (Song song : songs) {
                if (deletedMap.containsKey(song.getUuid())) {
                    continue;
                }
                if (!uploaded.getUuid().equals(song.getUuid()) && songService.matches(uploaded, song) && uploaded.getSongListElements().isEmpty() && !songHasCollection(uploaded)) {
                    if (songRepository.findOneByUuid(song.getUuid()) != null) {
                        try {
                            deletedMap.put(uploaded.getUuid(), true);
                            songService.deleteByUuid(uploaded.getUuid());
                        } catch (Exception e) {
                            e.printStackTrace();
                            --exceptionCounter;
                            if (exceptionCounter < 0) {
                                return;
                            }
                        }
                        break;
                    }
                }
            }
        }
    }

    /**
     * Batch job: scans languages for similar songs (public or non-public per {@code visibility}), merges version groups / creates song links per {@link com.bence.projector.server.utils.SongUtil}.
     * May take a long time; admin-only via {@code /admin/**}.
     */
    @RequestMapping(method = RequestMethod.GET, value = "/admin/markSimilarSongsAndSet")
    public ResponseEntity<Void> markSimilarSongsAndSetAdmin(HttpServletRequest httpServletRequest,
                                                            @RequestParam(value = "visibility", defaultValue = "public") String visibilityParam,
                                                            @RequestParam(value = "nearDuplicateCreatedFrom", required = false) String nearDuplicateCreatedFromParam) {
        final SongPublicScope visibility;
        try {
            visibility = SongPublicScope.fromRequestParam(visibilityParam);
        } catch (IllegalArgumentException ex) {
            return new ResponseEntity<>(HttpStatus.BAD_REQUEST);
        }
        final Date nearDuplicateCutoffDayStart;
        try {
            nearDuplicateCutoffDayStart = parseNearDuplicateCutoffDayStartOrNull(nearDuplicateCreatedFromParam);
        } catch (DateTimeParseException ex) {
            return new ResponseEntity<>(HttpStatus.BAD_REQUEST);
        }
        saveStatistics(httpServletRequest, statisticsService);
        markSimilarSongsAndSet(songService, languageService, songLinkRepository, songLinkService, songCollectionService, songCollectionElementService,
                visibility, nearDuplicateCutoffDayStart);
        return new ResponseEntity<>(HttpStatus.OK);
    }

    /**
     * Same as {@link #markSimilarSongsAndSetAdmin} but only for one language.
     */
    @RequestMapping(method = RequestMethod.GET, value = "/admin/markSimilarSongsAndSet/{languageId}")
    public ResponseEntity<Void> markSimilarSongsAndSetAdminForLanguage(HttpServletRequest httpServletRequest, @PathVariable final String languageId,
                                                                       @RequestParam(value = "visibility", defaultValue = "public") String visibilityParam,
                                                                       @RequestParam(value = "nearDuplicateCreatedFrom", required = false) String nearDuplicateCreatedFromParam) {
        Language language = languageService.findOneByUuid(languageId);
        if (language == null) {
            return new ResponseEntity<>(HttpStatus.NOT_FOUND);
        }
        final SongPublicScope visibility;
        try {
            visibility = SongPublicScope.fromRequestParam(visibilityParam);
        } catch (IllegalArgumentException ex) {
            return new ResponseEntity<>(HttpStatus.BAD_REQUEST);
        }
        final Date nearDuplicateCutoffDayStart;
        try {
            nearDuplicateCutoffDayStart = parseNearDuplicateCutoffDayStartOrNull(nearDuplicateCreatedFromParam);
        } catch (DateTimeParseException ex) {
            return new ResponseEntity<>(HttpStatus.BAD_REQUEST);
        }
        saveStatistics(httpServletRequest, statisticsService);
        markSimilarSongsAndSet(songService, language, songLinkRepository, songLinkService, songCollectionService, songCollectionElementService,
                visibility, nearDuplicateCutoffDayStart);
        return new ResponseEntity<>(HttpStatus.OK);
    }

    /**
     * Interprets {@code YYYY-MM-DD} as the start of that calendar day in the JVM default time zone (inclusive cutoff for {@code Song#getCreatedDate()}).
     */
    private static Date parseNearDuplicateCutoffDayStartOrNull(String nearDuplicateCreatedFromParam) throws DateTimeParseException {
        if (nearDuplicateCreatedFromParam == null || nearDuplicateCreatedFromParam.isBlank()) {
            return null;
        }
        LocalDate d = LocalDate.parse(nearDuplicateCreatedFromParam.trim(), DateTimeFormatter.ISO_LOCAL_DATE);
        try {
            return Date.from(d.atStartOfDay(ZoneId.systemDefault()).toInstant());
        } catch (DateTimeException ex) {
            throw new DateTimeParseException("Invalid nearDuplicateCreatedFrom day", nearDuplicateCreatedFromParam, 0, ex);
        }
    }

    @RequestMapping(method = RequestMethod.GET, value = "/admin/automaticallyReAssignLanguages")
    public void automaticallyReAssignLanguages(HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        setLanguagesForUnknown(songRepository, languageService);
    }

    @RequestMapping(method = RequestMethod.GET, value = "/admin/printALanguageWord/{languageId}")
    public String printALanguageWord(HttpServletRequest httpServletRequest, @PathVariable final String languageId) {
        return getLanguageWords_(languageId, true);
    }

    @RequestMapping(method = RequestMethod.GET, value = "/admin/printALanguageWordsSimple/{languageId}")
    public String printALanguageWordsSimple(HttpServletRequest httpServletRequest, @PathVariable final String languageId) {
        return getLanguageWords_(languageId, false);
    }

    private String getLanguageWords_(String languageId, boolean table) {
        Language language = languageService.findOneByUuid(languageId);
        if (language == null) {
            return "Language not found";
        }
        List<Language> languages = languageService.findAll();
        return getLanguageWords(songService.findAllByLanguage(language.getUuid()), languages, language, table);
    }

    @Scheduled(fixedRate = 5 * 60 * 1000)
    @SchedulerLock(name = "SongResource_checkEmptySongs", lockAtMostFor = "PT10M", lockAtLeastFor = "PT10S")
    public void checkEmptySongs_runEvery5Minute_() {
        List<Song> songsByVersesIsEmpty = getAllByVersesIsEmptyOrShort();
        int size = songsByVersesIsEmpty.size();
        if (size != 0) {
            System.out.println("Warning: found " + size + " empty songs!\t" + getDateFormatted2(new Date()));
            mailSenderService.sendEmailEmptySongs(songsByVersesIsEmpty);
        }
    }

    private List<Song> getAllByVersesIsEmptyOrShort() {
        List<Song> allByVersesIsEmpty = songRepository.findAllByVersesIsEmpty();
        List<Song> shortSongs = songRepository.findAllByVersesIsShort();
        allByVersesIsEmpty.addAll(shortSongs);
        return allByVersesIsEmpty;
    }

    @RequestMapping(method = RequestMethod.GET, value = "/admin/checkForEmptySongs")
    public ResponseEntity<Object> checkForEmptySongs() {
        List<Song> songsByVersesIsEmpty = getAllByVersesIsEmptyOrShort();
        int size = songsByVersesIsEmpty.size();
        if (size == 0) {
            printNotEmptySongsFound();
        } else {
            for (Song song : songsByVersesIsEmpty) {
                System.out.println(song.getSongLinkWithTitle());
            }
            System.out.println(size);
        }
        return new ResponseEntity<>(songAssembler.createDtoList(songsByVersesIsEmpty), HttpStatus.ACCEPTED);
    }

    @RequestMapping(method = RequestMethod.GET, value = "/admin/songsWithNoVerses")
    public ResponseEntity<Object> songsWithNoVerses(HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        List<Song> songs = songsWithNoVersesExcludingBackups();
        return new ResponseEntity<>(songAssembler.createDtoList(songs), HttpStatus.OK);
    }

    @RequestMapping(method = RequestMethod.POST, value = "/admin/deleteSongsWithNoVerses")
    public ResponseEntity<Object> deleteSongsWithNoVerses(HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        List<Song> songs = songsWithNoVersesExcludingBackups();
        int softDeletedCount = 0;
        int erasedCount = 0;
        for (Song song : songs) {
            if (song.isPublic()) {
                song.setDeleted(true);
                song.setModifiedDate(new Date());
                songService.save(song);
                softDeletedCount++;
            } else {
                songService.deleteByUuid(song.getUuid());
                erasedCount++;
            }
        }
        HashMap<String, Integer> result = new HashMap<>();
        result.put("softDeletedCount", softDeletedCount);
        result.put("erasedCount", erasedCount);
        return new ResponseEntity<>(result, HttpStatus.OK);
    }

    private List<Song> songsWithNoVersesExcludingBackups() {
        List<Song> songs = songRepository.findAllByVersesIsEmpty();
        List<Song> filtered = new ArrayList<>();
        for (Song song : songs) {
            if (!song.isBackUp()) {
                filtered.add(song);
            }
        }
        return filtered;
    }

    @RequestMapping(method = RequestMethod.GET, value = "/admin/deleteEmptySongs")
    public String deleteEmptySongs() {
        List<Song> songsByVersesIsEmpty = songRepository.findAllByVersesIsEmpty();
        int size = songsByVersesIsEmpty.size();
        if (size == 0) {
            printNotEmptySongsFound();
        } else {
            for (Song song : songsByVersesIsEmpty) {
                if (song.isDeleted()) {
                    songService.deleteByUuid(song.getUuid());
                }
            }
        }
        String s = "Deleted: " + size;
        System.out.println(s);
        return s;
    }

    private static void printNotEmptySongsFound() {
        System.out.println("No empty songs were found.");
    }

    private boolean songHasCollection(Song song) {
        return !songCollectionService.findAllBySong(song).isEmpty();
    }

    @RequestMapping(method = RequestMethod.PUT, value = "/password/api/song/{songId}")
    public ResponseEntity<Object> updateSongByPassword(@PathVariable final String songId,
                                                       @RequestBody final LoginSongDTO loginSongDTO,
                                                       HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        final User user = userService.findByEmail(loginSongDTO.getUsername());
        if (user != null) {
            if (getPasswordEncoder().matches(loginSongDTO.getPassword(), user.getPassword())) {
                return updateSong(songId, loginSongDTO.getSongDTO(), user);
            }
        }
        return null;
    }

    private ResponseEntity<Object> updateSong(String songId, SongDTO songDTO, User user) {
        Song song = songRepository.findOneByUuid(songId);
        if (song != null) {
            Date modifiedDate = song.getModifiedDate();
            if (modifiedDate != null && modifiedDate.compareTo(songDTO.getModifiedDate()) != 0) {
                return new ResponseEntity<>("Already modified", HttpStatus.CONFLICT);
            }
            songDTO.setModifiedDate(new Date());
            songAssembler.updateModel(song, songDTO);
        } else {
            song = songAssembler.createModel(songDTO);
        }
        song.setLastModifiedBy(user);
        song.setReviewerErased(null);
        final Song savedSong = songService.save(song);
        if (savedSong != null) {
            setSongSuggestionsReviewedForYoutubeUrl(savedSong, user);
            return new ResponseEntity<>(songAssembler.createDto(song), HttpStatus.ACCEPTED);
        }
        return new ResponseEntity<>("Could not update", HttpStatus.INTERNAL_SERVER_ERROR);
    }

    private PasswordEncoder getPasswordEncoder() {
        if (passwordEncoder == null) {
            passwordEncoder = new BCryptPasswordEncoder();
        }
        return passwordEncoder;
    }

    @RequestMapping(method = RequestMethod.GET, value = "/api/songs/similar/song/{songId}")
    @Transactional
    public ResponseEntity<Object> similarSongs(@PathVariable("songId") String songId, HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        Song song = songRepository.findOneByUuid(songId);
        if (song != null) {
            final List<Song> similar = songService.findAllSimilar(song);
            if (similar != null) {
                return new ResponseEntity<>(songAssembler.createDtoList(similar), HttpStatus.ACCEPTED);
            }
        }
        return new ResponseEntity<>(null, HttpStatus.NO_CONTENT);
    }

    @RequestMapping(method = RequestMethod.POST, value = "/api/songs/similar/song")
    public ResponseEntity<Object> similarSongsByPost(@RequestBody final SongDTO songDTO, HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        Song song = songAssembler.createModel(songDTO);
        final List<Song> similar = songService.findAllSimilar(song);
        if (similar != null) {
            return new ResponseEntity<>(songAssembler.createDtoList(similar), HttpStatus.ACCEPTED);
        }
        return new ResponseEntity<>(null, HttpStatus.NO_CONTENT);
    }

    @RequestMapping(method = RequestMethod.POST, value = "/api/song/validateWords")
    public ResponseEntity<Object> validateWords(@RequestBody final SongDTO songDTO, HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        Song song = songAssembler.createModel(songDTO);
        SongWordValidationResult result = songWordValidationService.validateWords(song);
        return new ResponseEntity<>(result, HttpStatus.ACCEPTED);
    }

    @RequestMapping(method = RequestMethod.PUT, value = "/api/song/{songId}/incViews")
    public ResponseEntity<Object> incrementViews(@PathVariable("songId") String songId, HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        Song song = songService.incrementViews(songId);
        if (song != null) {
            return new ResponseEntity<>(songAssembler.createDto(song), HttpStatus.ACCEPTED);
        }
        return new ResponseEntity<>(null, HttpStatus.NO_CONTENT);
    }

    @RequestMapping(method = RequestMethod.PUT, value = "/api/song/{songId}/incFavourites")
    public ResponseEntity<Object> incrementFavourites(@PathVariable("songId") String songId, HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        Song song = songService.incrementFavourites(songId);
        if (song != null) {
            return new ResponseEntity<>(songAssembler.createDto(song), HttpStatus.ACCEPTED);
        }
        return new ResponseEntity<>(null, HttpStatus.NO_CONTENT);
    }

    @RequestMapping(method = RequestMethod.POST, value = "admin/api/songVersionGroup/{songId1}/{songId2}")
    public ResponseEntity<Object> mergeSongVersionGroupCall(@PathVariable("songId1") String songId1, @PathVariable("songId2") String songId2, HttpServletRequest httpServletRequest) {
        if (songId1.equals(songId2)) {
            return new ResponseEntity<>("Same song", HttpStatus.CONFLICT);
        }
        Song song1 = songRepository.findOneByUuid(songId1);
        Song song2 = songRepository.findOneByUuid(songId2);
        if (song1 == null || song2 == null) {
            return new ResponseEntity<>("Null", HttpStatus.NO_CONTENT);
        }
        saveStatistics(httpServletRequest, statisticsService);
        mergeSongVersionGroup(song1, song2, songService);
        return new ResponseEntity<>("Merged", HttpStatus.ACCEPTED);
    }

    public static void mergeSongVersionGroup(Song song1, Song song2, SongService songService) {
        mergeSongVersionGroup(song1, song2, songService, null);
    }

    /**
     * @param maxCombinedMemberCount if non-null, merge is skipped when the two version groups together
     *                               would contain more than this many songs (avoids large automatic merges).
     * @return false only when the limit blocked a merge that would otherwise have run; true otherwise
     */
    public static boolean mergeSongVersionGroup(Song song1, Song song2, SongService songService, Integer maxCombinedMemberCount) {
        String song1VersionGroup = getUuidFromVersionGroupSong(song1);
        String song2VersionGroup = getUuidFromVersionGroupSong(song2);
        if (song1VersionGroup == null) {
            song1VersionGroup = song1.getUuid();
        }
        if (song2VersionGroup == null) {
            song2VersionGroup = song2.getUuid();
        }
        if (!song1VersionGroup.equals(song2VersionGroup)) {
            List<Song> allByVersionGroup1 = songService.findAllByVersionGroup(song1VersionGroup);
            List<Song> allByVersionGroup2 = songService.findAllByVersionGroup(song2VersionGroup);
            int size1 = allByVersionGroup1.size();
            int size2 = allByVersionGroup2.size();
            if (maxCombinedMemberCount != null && size1 + size2 > maxCombinedMemberCount) {
                String t1 = song1.getTitle() != null ? song1.getTitle() : "";
                String t2 = song2.getTitle() != null ? song2.getTitle() : "";
                System.out.println("[mergeSongVersionGroup] Skipped auto-merge: combined version groups "
                        + size1 + " + " + size2 + " = " + (size1 + size2) + " exceed limit " + maxCombinedMemberCount
                        + " ('" + t1 + "' " + song1.getUuid() + " / '" + t2 + "' " + song2.getUuid() + ")");
                return false;
            }
            if (size1 == size2) {
                double sum1 = 0;
                for (Song song : allByVersionGroup1) {
                    sum1 += song.getModifiedDate().getTime();
                }
                double sum2 = 0;
                for (Song song : allByVersionGroup2) {
                    sum2 += song.getModifiedDate().getTime();
                }
                if (sum1 < sum2) {
                    ++size1;
                } else {
                    ++size2;
                }
            }
            if (size1 < size2) {
                setVersionGroupToOther(song2VersionGroup, allByVersionGroup1, songService);
            } else {
                setVersionGroupToOther(song1VersionGroup, allByVersionGroup2, songService);
            }
        }
        return true;
    }

    private static void setVersionGroupToOther(String song2VersionGroup, List<Song> allByVersionGroup1, SongService songService) {
        Date date = new Date();
        Song oneByUuid = songService.findOneByUuid(song2VersionGroup);
        songService.updateVersionGroupForSongs(allByVersionGroup1, oneByUuid, date);
    }

    @RequestMapping(method = RequestMethod.POST, value = "admin/api/songVersionGroup/remove/{songId}")
    public ResponseEntity<Object> removeFromSongVersionGroup(@PathVariable("songId") String songId, HttpServletRequest httpServletRequest) {
        Song song = songRepository.findOneByUuid(songId);
        if (song == null) {
            return new ResponseEntity<>("Null", HttpStatus.NO_CONTENT);
        }
        saveStatistics(httpServletRequest, statisticsService);
        applyRemoveFromSongVersionGroup(song);
        return new ResponseEntity<>("Removed", HttpStatus.ACCEPTED);
    }

    private void applyRemoveFromSongVersionGroup(Song song) {
        songService.removeFromVersionGroup(song);
    }

    private static String getUuidFromVersionGroupSong(Song song) {
        if (song == null) {
            return null;
        }
        return song.getVersionGroupUuid();
    }

    @RequestMapping(method = RequestMethod.GET, value = "/api/songs/versionGroup/{id}")
    @Transactional
    public List<SongDTO> getSongsByVersionGroup(@PathVariable("id") String id) {
        List<Song> allByVersionGroup = songService.findAllByVersionGroup(id);
        return songAssembler.createDtoList(allByVersionGroup);
    }

    @RequestMapping(method = RequestMethod.GET, value = "/api/songsYoutube")
    @Transactional
    public List<SongTitleDTO> getSongsContainingYoutubeUrl() {
        List<Song> allContainingYoutubeUrl = songService.findAllContainingYoutubeUrl();
        return songTitleAssembler.createDtoList(allContainingYoutubeUrl);
    }

    @RequestMapping(method = RequestMethod.GET, value = "admin/api/songTitlesReviewed/user/{userId}")
    public List<SongTitleDTO> getSongTitlesReviewedByUser(@PathVariable String userId) {
        User user = userService.findOneByUuid(userId);
        List<Song> songs = songService.findAllReviewedByUser(user);
        return songTitleAssembler.createDtoList(songs);
    }

    @RequestMapping(method = RequestMethod.GET, value = "user/api/song/{uuid}/hasReviewerRoleForSong")
    public ResponseEntity<BooleanResponse> hasReviewerRoleForSongApi(@PathVariable("uuid") String uuid, Principal principal) {
        User user = getUserFromPrincipal(principal);
        BooleanResponse booleanResponse = new BooleanResponse();
        booleanResponse.setResponse(hasReviewerRoleForSong(user, songRepository.findOneByUuid(uuid)));
        return new ResponseEntity<>(booleanResponse, HttpStatus.ACCEPTED);
    }

    private User getUserFromPrincipal(Principal principal) {
        return getUserFromPrincipalAndUserService(principal, userService);
    }

    @RequestMapping(method = RequestMethod.GET, value = "/admin/api/songTitlesContainingYouTube")
    @Transactional
    public List<SongTitleDTO> getAllSongTitlesContainingYouTube(HttpServletRequest httpServletRequest) {
        saveStatistics(httpServletRequest, statisticsService);
        return getSongsContainingYoutubeUrl();
    }
}
