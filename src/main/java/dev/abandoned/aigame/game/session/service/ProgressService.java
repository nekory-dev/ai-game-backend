package dev.abandoned.aigame.game.session.service;

import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.game.session.entity.GameSession;
import dev.abandoned.aigame.game.session.entity.UserUnlock;
import dev.abandoned.aigame.game.session.logic.GameState;
import dev.abandoned.aigame.game.session.repository.GameSessionRepository;
import dev.abandoned.aigame.game.session.repository.UserUnlockRepository;
import dev.abandoned.aigame.view.GateRules;
import dev.abandoned.aigame.profile.repository.UserProfileRepository;
import dev.abandoned.aigame.ui.UiTextService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** 계정 전체 게임의 달성 현황 집계. 캐릭터 선택 화면과 타이틀 화면의 해금 조건으로 사용. */
@Service
public class ProgressService {

    /** 타이틀 테마 값. 기본은 항상 선택할 수 있고 나머지는 해당 이스터에그를 해금한 계정만 선택할 수 있다. */
    public static final String THEME_DEFAULT = "DEFAULT";
    public static final String THEME_NOA = "NOA";
    public static final String THEME_ROWAN = "ROWAN";
    /** 시작 화면 종류. 포스터는 항상, 나머지는 조건을 만족한 계정만 선택할 수 있다 (해금 순서대로 나열) */
    public static final String SPLASH_POSTER = "poster";
    public static final String SPLASH_INDOOR = "indoor";
    public static final String SPLASH_LIVE2D = "live2d";
    private static final List<String> SPLASH_ORDER = List.of(SPLASH_POSTER, SPLASH_INDOOR, SPLASH_LIVE2D);
    /** 모자이크 없는 시작 화면 그림을 받는 주소 (Noa 외모가 공개되는 계정에게만 진행 응답에 실린다) */
    public static final String TITLE_ART_URL = "/api/game/title-art";
    /** 라이브2D 영상 주소 (라이브2D 를 선택할 수 있는 계정만 받는다) */
    public static final String TITLE_VIDEO_URL = "/api/game/title-video";
    /** 종류와 레이아웃(세로 tall 이 기본, 가로 wide)별 그림. 라이브2D 는 영상을 받기 전과 재생이 막혔을 때 쓰는 정지 화면 */
    private static final java.util.Map<String, String[]> SPLASH_ART = java.util.Map.of(
            SPLASH_POSTER, new String[] {"secret/title/poster-clear.webp", "secret/title/poster-wide-clear.webp"},
            SPLASH_INDOOR, new String[] {"secret/title/indoor-tall-clear.webp", "secret/title/indoor-clear.webp"},
            SPLASH_LIVE2D, new String[] {"secret/title/live2d-poster.webp", "secret/title/live2d-wide-poster.webp"});
    private static final String[] LIVE2D_VIDEO = {"secret/title/live2d.mp4", "secret/title/live2d-wide.mp4"};

    private final GameSessionRepository sessions;
    private final UserUnlockRepository unlocks;
    private final UiTextService texts;
    private final UserProfileRepository profiles;

    public ProgressService(GameSessionRepository sessions, UserUnlockRepository unlocks, UiTextService texts, UserProfileRepository profiles) {
        this.sessions = sessions;
        this.unlocks = unlocks;
        this.texts = texts;
        this.profiles = profiles;
    }

    /** [0] 테마의 해금 키 (기본 테마는 해금이 필요 없어 null) */
    public static String unlockKeyOf(String theme) {
        return THEME_NOA.equals(theme) ? UserUnlock.EASTER_EGG_NOA : THEME_ROWAN.equals(theme) ? UserUnlock.EASTER_EGG_ROWAN : null;
    }

    /** [0-1] 해금 키의 테마 (테마와 무관한 키는 null) */
    public static String themeOfUnlock(String key) {
        return UserUnlock.EASTER_EGG_NOA.equals(key) ? THEME_NOA : UserUnlock.EASTER_EGG_ROWAN.equals(key) ? THEME_ROWAN : null;
    }

    /**
     * [1] 계정 달성 현황 조회
     *
     * 작업 중 세션과 슬롯 저장본 전체에서 Noa 호감도 최고값 집계.
     *
     * @return highestNoaAffinity, 이스터에그 해금 여부, 저장 게임 존재 여부
     */
    public ObjectNode progress(long userId) {
        double bestNoa = 0;
        List<GameSession> all = new java.util.ArrayList<>(sessions.findWorking(userId));
        all.addAll(sessions.findByUserIdAndSlotIsNotNull(userId));
        for (GameSession s : all) {
            for (JsonNode r : GameState.parse(s.getState()).status().path("relationships")) {
                if ("noa".equals(r.path("targetId").asString(null))) bestNoa = Math.max(bestNoa, r.path("affinity").asDouble(0));
            }
        }
        List<UserUnlock> rows = unlocks.findByUserId(userId);
        List<String> keys = rows.stream().map(UserUnlock::getUnlockKey).toList();
        ObjectNode n = JsonNodeFactory.instance.objectNode();
        n.put("highestNoaAffinity", bestNoa);
        n.put("isEasterEggUnlocked", keys.contains(UserUnlock.EASTER_EGG_NOA));
        n.put("isRowanEasterEggUnlocked", keys.contains(UserUnlock.EASTER_EGG_ROWAN));
        n.put("hasSavedGame", !all.isEmpty());
        n.put("titleTheme", resolveTitleTheme(userId, rows));
        if (bestNoa >= GateRules.NOA_PERSONALITY) n.put("titleArt", TITLE_ART_URL);
        ArrayNode themes = n.putArray("themes");
        availableThemes(rows).forEach(themes::add);
        List<String> splash = availableSplash(bestNoa, keys);
        ArrayNode variants = n.putArray("splashVariants");
        splash.forEach(variants::add);
        n.put("splashVariant", resolveSplash(userId, splash));
        return n;
    }

    /**
     * [1-0] 모자이크 없는 시작 화면 그림 (해당 종류를 선택할 수 있는 계정만)
     *
     * 포스터와 실내는 Noa 외모가 공개되는 호감도(GateRules.NOA_PERSONALITY)부터, 라이브2D 의 정지 화면은 Noa 이스터에그 해금부터 받는다.
     *
     * @param variant 시작 화면 종류 (없거나 알 수 없으면 포스터)
     * @param layout "wide" 면 가로 화면용, 그 밖의 값은 세로 화면용
     * @throws ApiException 404 조건에 못 미치거나 그림이 없을 때 (구분하지 않는다)
     */
    public byte[] titleArt(long userId, String variant, String layout) {
        String v = variant == null || !SPLASH_ART.containsKey(variant) ? SPLASH_POSTER : variant;
        ObjectNode n = progress(userId);
        List<String> available = new ArrayList<>();
        n.path("splashVariants").forEach(x -> available.add(x.asString("")));
        boolean allowed = available.contains(v)
                // 포스터는 항상 선택할 수 있지만 모자이크 없는 그림은 Noa 외모가 공개되는 계정만 받는다 (모자이크 그림은 프런트 번들에 있다)
                && (!SPLASH_POSTER.equals(v) || n.path("highestNoaAffinity").asDouble(0) >= GateRules.NOA_PERSONALITY);
        if (!allowed) throw new ApiException(HttpStatus.NOT_FOUND, "Not found.");
        return readResource(SPLASH_ART.get(v)[layoutIndex(layout)]);
    }

    /** [1-0-1] 기존 호출 호환: 포스터 */
    public byte[] titleArt(long userId, String layout) {
        return titleArt(userId, SPLASH_POSTER, layout);
    }

    /**
     * [1-0-2] 라이브2D 영상 (라이브2D 를 선택할 수 있는 계정만)
     *
     * 부분 요청(Range)은 컨트롤러가 Resource 로 응답하며 처리한다.
     *
     * @throws ApiException 404 조건에 못 미칠 때
     */
    public org.springframework.core.io.Resource titleVideo(long userId, String layout) {
        if (!availableSplash(userId).contains(SPLASH_LIVE2D)) throw new ApiException(HttpStatus.NOT_FOUND, "Not found.");
        org.springframework.core.io.Resource res = new org.springframework.core.io.ClassPathResource(LIVE2D_VIDEO[layoutIndex(layout)]);
        if (!res.exists()) throw new ApiException(HttpStatus.NOT_FOUND, "Not found.");
        return res;
    }

    private static int layoutIndex(String layout) {
        return "wide".equals(layout) ? 1 : 0;
    }

    private static byte[] readResource(String resource) {
        try (java.io.InputStream in = ProgressService.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) throw new ApiException(HttpStatus.NOT_FOUND, "Not found.");
            return in.readAllBytes();
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Cannot read the title art", e);
        }
    }

    /** [1-0-3] 계정이 선택할 수 있는 시작 화면 종류 (진행 현황을 다시 집계한다) */
    private List<String> availableSplash(long userId) {
        ObjectNode n = progress(userId);
        List<String> out = new ArrayList<>();
        n.path("splashVariants").forEach(x -> out.add(x.asString("")));
        return out;
    }

    /**
     * [1-0-4] 선택할 수 있는 시작 화면 종류
     *
     * 포스터는 항상, 실내는 Noa 외모가 공개되는 호감도부터, 라이브2D 는 Noa 이스터에그를 해금한 계정만 포함한다.
     * 선택할 수 없는 종류는 이름도 내려가지 않는다. 해금 순서대로 나열한다.
     */
    private static List<String> availableSplash(double bestNoa, List<String> unlockKeys) {
        List<String> out = new ArrayList<>();
        out.add(SPLASH_POSTER);
        if (bestNoa >= GateRules.NOA_PERSONALITY) out.add(SPLASH_INDOOR);
        if (unlockKeys.contains(UserUnlock.EASTER_EGG_NOA)) out.add(SPLASH_LIVE2D);
        return out;
    }

    /**
     * [1-0-5] 시작 화면에 적용할 종류 결정
     *
     * 저장된 선택이 지금 선택 가능하면 그것을, 아니면 선택 가능한 것 중 가장 늦게 해금되는 종류를 쓴다.
     */
    private String resolveSplash(long userId, List<String> available) {
        String stored = profiles.findById(userId).map(p -> p.getSplashVariant()).orElse(null);
        if (stored != null && available.contains(stored)) return stored;
        return SPLASH_ORDER.stream().filter(available::contains).reduce((a, b) -> b).orElse(SPLASH_POSTER);
    }

    /**
     * [1-0-6] 이용자가 시작 화면 종류 선택
     *
     * @throws ApiException 알 수 없는 값과 선택할 수 없는 종류는 같은 400 응답 (잠긴 종류의 존재를 알려주지 않음)
     */
    @Transactional
    public void chooseSplashVariant(long userId, String variant) {
        if (variant == null || !availableSplash(userId).contains(variant)) throw new ApiException(HttpStatus.BAD_REQUEST, "Unknown splash.");
        profiles.findById(userId).ifPresent(p -> p.chooseSplashVariant(variant, System.currentTimeMillis()));
    }

    /**
     * [1-1] 선택할 수 있는 타이틀 테마 목록
     *
     * 기본은 항상 포함하고 해금한 이스터에그의 테마만 더한다. 해금하지 않은 테마는 이름도 내려가지 않는다.
     */
    private static List<String> availableThemes(List<UserUnlock> rows) {
        List<String> out = new ArrayList<>();
        out.add(THEME_DEFAULT);
        for (UserUnlock u : rows) {
            String theme = themeOfUnlock(u.getUnlockKey());
            if (theme != null && !out.contains(theme)) out.add(theme);
        }
        return out;
    }

    /**
     * [1-2] 타이틀에 적용할 테마 결정
     *
     * 저장된 값(선택이나 가장 최근 발동)이 지금 선택 가능하면 그것을 쓴다. 저장된 값이 없거나 쓸 수 없으면 해금 시각이 가장 최근인
     * 테마를 쓰고 (같으면 Rowan), 해금이 없으면 기본 테마를 쓴다.
     */
    private String resolveTitleTheme(long userId, List<UserUnlock> rows) {
        List<String> available = availableThemes(rows);
        String stored = profiles.findById(userId).map(p -> p.getTitleTheme()).orElse(null);
        if (stored != null && available.contains(stored)) return stored;
        return rows.stream()
                .filter(u -> themeOfUnlock(u.getUnlockKey()) != null)
                .max(Comparator.comparingLong(UserUnlock::getCreatedAt).thenComparing(u -> THEME_ROWAN.equals(themeOfUnlock(u.getUnlockKey())) ? 1 : 0))
                .map(u -> themeOfUnlock(u.getUnlockKey()))
                .orElse(THEME_DEFAULT);
    }

    /**
     * [1-3] 이용자가 타이틀 테마 선택
     *
     * @throws ApiException 알 수 없는 값과 해금하지 않은 테마는 같은 400 응답 (해금하지 않은 테마의 존재를 알려주지 않음)
     */
    @Transactional
    public void chooseTitleTheme(long userId, String theme) {
        List<UserUnlock> rows = unlocks.findByUserId(userId);
        if (theme == null || !availableThemes(rows).contains(theme)) throw new ApiException(HttpStatus.BAD_REQUEST, "Unknown theme.");
        profiles.findById(userId).ifPresent(p -> p.chooseTitleTheme(theme, System.currentTimeMillis()));
    }

    /**
     * [1-4] 이스터에그 발동(새로 해금, 모드 전환) 시 타이틀 테마 기록
     *
     * 호출자의 트랜잭션 안에서 실행한다. 해금하지 않은 테마는 기록하지 않는다.
     */
    public void recordTitleTheme(long userId, String theme, long now) {
        String key = unlockKeyOf(theme);
        if (key == null || !unlocks.existsById(new UserUnlock.Key(userId, key))) return;
        profiles.findById(userId).ifPresent(p -> p.chooseTitleTheme(theme, now));
    }

    /**
     * [2] 타이틀 화면용 달성 현황: [1] 에 화면 문구를 더한다
     *
     * texts 에는 해금된 모드의 타이틀 문구(title.rowan.*, title.noa.*)와 마스코트 문구(mascot.rowan.*, mascot.noa.*), 이스터에그 이벤트 문구(secret.rowan.*, secret.noa.*, secret.egg.*), 개발자(관리자 계정) 전용 문구(dev.*), Noa 해금 전의 선택 화면 경고 문구(setup.noaWarning, 호감도 구간별 한 줄)만 들어간다. 조건을 만족하지 않으면 키 자체가 내려가지 않는다.
     *
     * @param lang 요청 언어 (지원하지 않으면 기본 언어)
     * @param developer 개발자 도구 문구(dev.*)를 포함할지 여부 (관리자 계정만 true)
     */
    public ObjectNode progressWithTexts(long userId, String lang, boolean developer) {
        ObjectNode n = progress(userId);
        n.put("developer", developer);   // 개발자 도구 사용 허용 여부 (화면의 개발자 모드 버튼 활성화 기준)
        ObjectNode t = n.putObject("texts");
        String resolved = texts.resolve(lang);
        if (n.path("isRowanEasterEggUnlocked").asBoolean(false)) {
            texts.gated(resolved, "title.rowan.").forEach(t::put);
            texts.gated(resolved, "mascot.rowan.").forEach(t::put);
            texts.gated(resolved, "secret.rowan.").forEach(t::put);
        }
        if (n.path("isEasterEggUnlocked").asBoolean(false)) {
            texts.gated(resolved, "title.noa.").forEach(t::put);
            texts.gated(resolved, "mascot.noa.").forEach(t::put);
            texts.gated(resolved, "secret.noa.").forEach(t::put);
        }
        if (n.path("isRowanEasterEggUnlocked").asBoolean(false) || n.path("isEasterEggUnlocked").asBoolean(false)) {
            texts.gated(resolved, "secret.egg.").forEach(t::put);
        }
        // 시작 화면 종류의 이름: 선택할 수 있는 종류의 것만 내려간다 (잠긴 종류의 존재를 알려주지 않음)
        for (JsonNode v : n.path("splashVariants")) {
            texts.gated(resolved, "splash.variant." + v.asString("")).forEach(t::put);
            if (SPLASH_INDOOR.equals(v.asString(""))) texts.gated(resolved, "splash.indoor.").forEach(t::put);   // 실내 화면의 인물 라벨
        }
        // 모자이크가 풀린 포스터(Noa 외모 공개 호감도 이상)의 왼쪽 위 문구
        if (n.has("titleArt")) texts.gated(resolved, "splash.poster.").forEach(t::put);
        if (developer) texts.gated(resolved, "dev.").forEach(t::put);
        // Noa 선택 화면의 경고 문구: 계정의 Noa 최고 호감도 구간(200, 500, 800 미만, 그 이상)에 맞는 한 줄만 보낸다 (해금 전에만)
        double best = n.path("highestNoaAffinity").asDouble(0);
        if (best < 1000) {
            int band = best < 200 ? 1 : best < 500 ? 2 : best < 800 ? 3 : 4;
            String line = texts.gated(resolved, "setup.noaWarning." + band).get("setup.noaWarning." + band);
            if (line != null) t.put("setup.noaWarning", line);
        }
        return n;
    }
}
