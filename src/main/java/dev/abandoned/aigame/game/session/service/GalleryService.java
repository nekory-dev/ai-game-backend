package dev.abandoned.aigame.game.session.service;

import dev.abandoned.aigame.common.KoreanJosa;
import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.game.CharacterNames;
import dev.abandoned.aigame.game.GameData;
import dev.abandoned.aigame.game.session.entity.GameSession;
import dev.abandoned.aigame.game.session.logic.GameState;
import dev.abandoned.aigame.game.session.logic.GenderText;
import dev.abandoned.aigame.game.session.logic.InitialStateFactory;
import dev.abandoned.aigame.view.ClientViewAssembler;
import dev.abandoned.aigame.view.GateRules;
import dev.abandoned.aigame.view.GateState;
import dev.abandoned.aigame.view.OpaqueIds;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/**
 * 플레이어에게 공개 가능한 범위의 갤러리와 엑스트라 인원 매뉴얼 조립. 공개 규칙은 TS GalleryDisplay.tsx, ExtraNPCManual.tsx 이식,
 * 데이터는 gallery.json. 모든 판정은 서버에서 끝낼 것: 잠긴 타일에는 내용을 일절 싣지 않는다.
 */
@Service
public class GalleryService {
    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    static final String PORTRAIT_PATH = "/api/game/sessions/%s/portraits/%s";

    private final GameData data;

    /** [0] 지금 게임 언어의 데이터 묶음 (공개 메서드가 게임 언어 범위를 열어 둔다) */
    private GameData data() {
        return data.forLanguage(dev.abandoned.aigame.game.PromptLanguage.current());
    }

    public GalleryService(GameData data) {
        this.data = data;
    }

    /**
     * [1] 갤러리 항목 조립 (잠금/사망/Echo 공개 규칙 반영)
     *
     * 잠긴 Noa 초상화는 불투명 ID 와 locked 플래그만 반환. 모든 텍스트는 redact 로 마스킹.
     *
     * @return categories 와 items 를 담은 갤러리 객체
     */
    public ObjectNode gallery(GameSession session, GameState state) {
        try (dev.abandoned.aigame.game.PromptLanguage.Scope ignored = dev.abandoned.aigame.game.PromptLanguage.use(state.language())) {
            GateState g = ClientViewService.gate(session, state);
            double rowan = g.affinityOf("rowan");
            boolean noaLocked = state.rowanEasterEggActive() || g.affinityOf("noa") < 500;
            boolean echoUnlocked = g.has(GateRules.ECHO_REVEALED) || g.affinityOf("echo") >= 800;
            // Echo 설명 3단계: 비공개 / Alex이 직접 마주친 뒤(ECHO_ENCOUNTERED) / 정체 공개 이후
            boolean echoEncountered = g.has("ECHO_ENCOUNTERED");
            JsonNode source = data().galleryData();
            JsonNode rules = source.get("rules");

            ObjectNode out = F.objectNode();
            out.set("categories", source.get("categories").deepCopy());
            ArrayNode items = out.putArray("items");
            for (JsonNode raw : source.get("items")) {
                String id = raw.path("id").asString("");
                String characterId = raw.path("characterId").asString("");
                if (characterId.equals("echo") && !GateRules.echoGalleryVisible(g)) continue;
                if (characterId.equals("quill") && !g.has("QUILL_ENCOUNTERED")) continue;   // 만나기 전에는 항목 자체가 내려가지 않는다
                if (id.equals("noa-portrait") && noaLocked) {
                    ObjectNode locked = items.addObject();
                    locked.put("id", "locked-" + OpaqueIds.of(session.getSalt(), "noa").substring(4));
                    locked.put("locked", true);
                    locked.set("topCategory", raw.get("topCategory").deepCopy());
                    locked.set("categories", raw.get("categories").deepCopy());
                    continue;
                }
                ObjectNode item = items.addObject();
                item.put("id", id);
                item.set("title", raw.get("title").deepCopy());
                String detailTitle = raw.path("title").asString();
                String description = raw.path("description").asString();
                if (id.equals("victor-portrait") && rowan >= 300) {
                    detailTitle = detailTitle + " [DECEASED]";
                    description = rules.path("victorDeceasedDescription").asString();
                }
                // Rowan는 승진(ROWAN_TRAGEDY_300) 뒤 이사 설명으로 교체
                if (characterId.equals("rowan") && g.has("ROWAN_TRAGEDY_300")) description = rules.path("rowanDescriptionDirector").asString();
                if (characterId.equals("echo")) {
                    description = rules.path(echoUnlocked ? "echoDescriptionRevealed" : echoEncountered ? "echoDescriptionEncountered" : "echoDescriptionHidden").asString();
                }
                item.put("detailTitle", detailTitle);
                item.put("description", description);
                List<Image> images = unlockedImages(session, g, raw);
                if (!images.isEmpty()) {
                    // 여러 장의 일러스트: 가장 최근에 공개된 것이 기본, 번호(no)는 선언 순서이고 공개된 것만 내려간다
                    Image latest = images.get(images.size() - 1);
                    item.put("imageUrl", latest.url());
                    if (latest.label() != null) item.put("imageLabel", latest.label());   // 화면에 글자로 보일 이름 (실제 주소는 보이지 않게, 공개 경로 사진은 생략)
                    if (latest.thumbUrl() != null) item.put("thumbUrl", latest.thumbUrl());
                    ArrayNode list = item.putArray("images");
                    for (Image image : images) {
                        ObjectNode entry = list.addObject().put("no", image.no()).put("url", image.url());
                        if (image.label() != null) entry.put("label", image.label());
                    }
                } else {
                    String url = imageUrl(session, raw);
                    item.put("imageUrl", url);
                    if (url.startsWith("/api/")) item.put("imageLabel", secretLabel(1));   // Noa의 보호된 경로
                    String thumb = thumbUrl(session, raw.path("thumb").asString(""), raw.path("characterId").asString(raw.path("id").asString("")) + "#thumb");
                    if (thumb != null) item.put("thumbUrl", thumb);
                }
                if (!characterId.isEmpty()) item.put("characterId", characterId);
                ObjectNode look = lookFor(characterId, echoEncountered || echoUnlocked);
                if (look != null) item.set("look", look);
                item.set("categories", raw.get("categories").deepCopy());
                item.set("topCategory", raw.get("topCategory").deepCopy());
                ArrayNode pools = item.putArray("commentPools");
                for (JsonNode pool : raw.path("commentPools")) {
                    String author = pool.path("author").asString("");
                    ObjectNode p = (ObjectNode) pool.deepCopy();
                    if (rowan >= 300) {
                        if (author.equals("Victor")) continue;
                        // 사망 뒤 Victor 초상화에는 Alex과 Rowan 모두 말없이 지나간다
                        if (id.equals("victor-portrait") && (author.equals("Alex") || author.equals("Rowan"))) p.putArray("variants").add("...");
                    }
                    // 직접 마주치기 전에는 Alex, Rowan, Jules 모두 Echo에 대해 말을 잇지 못한다 (생존을 암시하는 대사 차단)
                    if (characterId.equals("echo") && (author.equals("Alex") || author.equals("Rowan") || author.equals("Jules")) && !echoEncountered) p.putArray("variants").add("...");
                    pools.add(p);
                }
                redact(item, g);
            }
            return out;
        }
    }

    /**
     * [1-1] 갤러리 항목의 외형 (키, 몸무게, 머리색, 눈색, 기타)
     *
     * 항목 자체의 공개 조건(Noa 호감도 500, Echo는 Alex만, Quill는 만난 뒤)은 호출하는 쪽이 이미 걸렀다.
     * Echo는 마주치기 전에는 외형 전체를 숨기고, 만난 뒤에는 기계 몸 단서(기타 칸)까지 보여 준다.
     */
    private ObjectNode lookFor(String characterId, boolean echoSeen) {
        if (characterId.isEmpty()) return null;
        ObjectNode look = data().lookOf(characterId);
        if (look == null) return null;
        if (characterId.equals("echo")) {   // 만나기 전에는 숨기고, 만난 뒤에는 전뇌화 후의 외형
            if (!echoSeen) return null;
            ObjectNode after = data().lookAfterOf(characterId);
            return (after != null ? after : look).deepCopy();
        }
        return look.deepCopy();
    }

    /**
     * [1-2] 보호된(시크릿) 그림의 화면 표시용 이름
     *
     * 실제 주소(`/api/game/sessions/<세션>/portraits/<토큰>`)에는 세션 ID 와 토큰이 들어 있어 화면에 글자로 보이면 스크린샷으로 새어 나간다.
     * 이미지 요청에는 실제 주소를 쓰고, 화면의 파일 경로 표시는 이 이름만 쓴다. 인물 이름은 담지 않는다 (공개 전 인물의 이름이 드러나지 않게).
     */
    private static String secretLabel(int no) {
        return "SECURE://ARCHIVE/IMG_%02d".formatted(no);
    }

    /**
     * [2] 항목 이미지 URL 결정
     *
     * Noa는 불투명 토큰 초상화 경로, 그 외는 imagePath 그대로 반환 (여러 장의 비밀 일러스트는 unlockedImages).
     */
    private String imageUrl(GameSession session, JsonNode raw) {
        String characterId = raw.path("characterId").asString("");
        if (characterId.equals("noa")) {
            return PORTRAIT_PATH.formatted(session.getId(), OpaqueIds.of(session.getSalt(), characterId));
        }
        return raw.path("imagePath").asString();
    }

    /**
     * [3] 숨김 캐릭터 초상화 바이트 조회
     *
     * 갤러리에 노출 중일 때만 반환. 미지 토큰, 잠금, 미조우는 구분 없이 동일한 404 처리.
     *
     * @param token 불투명 캐릭터 토큰
     * @throws ApiException 노출 조건 미충족 시 404 NOT_FOUND
     */
    public byte[] portrait(GameSession session, GameState state, String token) {
        try (dev.abandoned.aigame.game.PromptLanguage.Scope ignored = dev.abandoned.aigame.game.PromptLanguage.use(state.language())) {
            GateState g = ClientViewService.gate(session, state);
            if (OpaqueIds.of(session.getSalt(), "noa").equals(token)) {
                if (!state.rowanEasterEggActive() && g.affinityOf("noa") >= 500) return data().portrait("noa");
                throw new ApiException(HttpStatus.NOT_FOUND, "Not found.");
            }
            // Noa의 미리보기: 원본 사진과 같은 해금 조건
            if (OpaqueIds.of(session.getSalt(), "noa#thumb").equals(token)) {
                if (!state.rowanEasterEggActive() && g.affinityOf("noa") >= 500) {
                    for (JsonNode raw : data().galleryData().path("items")) {
                        String file = raw.path("thumb").asString("");
                        if ("noa".equals(raw.path("characterId").asString("")) && !file.isBlank() && !file.startsWith("/")) return data().secretImage(file);
                    }
                }
                throw new ApiException(HttpStatus.NOT_FOUND, "Not found.");
            }
            // 여러 장의 비밀 일러스트와 그 미리보기: 토큰 -> (항목, 이미지) 를 찾고 항목 노출과 이미지 공개 조건을 함께 확인
            for (JsonNode raw : data().galleryData().path("items")) {
                if (!raw.has("images") || !itemVisible(raw, g)) continue;
                // Noa의 그림은 항목 자체의 공개 조건(Noa 외모 공개 호감도, Rowan 이스터에그가 켜지지 않음)을 먼저 만족해야 한다
                if ("noa".equals(raw.path("characterId").asString("")) && (state.rowanEasterEggActive() || g.affinityOf("noa") < GateRules.NOA_PERSONALITY)) continue;
                for (JsonNode image : raw.path("images")) {
                    if (!unlocked(image.path("unlock").asString(""), g)) continue;
                    String key = imageKey(raw, image);
                    if (image.has("file") && OpaqueIds.of(session.getSalt(), key).equals(token)) return data().secretImage(image.path("file").asString());
                    String thumb = image.path("thumb").asString("");
                    if (!thumb.isBlank() && !thumb.startsWith("/") && OpaqueIds.of(session.getSalt(), key + "#thumb").equals(token)) return data().secretImage(thumb);
                }
            }
            throw new ApiException(HttpStatus.NOT_FOUND, "Not found.");
        }
    }

    /** 여러 장의 일러스트 한 장 (no = 선언 순서 번호, url = 불투명 토큰 경로 또는 공개 경로, label = 화면 표시 이름(공개 경로는 null), thumbUrl = 미리보기 주소(없으면 null)) */
    private record Image(int no, String url, String label, String thumbUrl) {}

    /** [3-1] 항목에 선언된 일러스트 중 공개 조건을 만족한 것만 선언 순서대로 조회 (images 가 없는 항목은 빈 목록) */
    private List<Image> unlockedImages(GameSession session, GateState g, JsonNode raw) {
        List<Image> out = new java.util.ArrayList<>();
        int no = 0;
        for (JsonNode image : raw.path("images")) {
            no++;
            if (!unlocked(image.path("unlock").asString(""), g)) continue;
            // path 는 상시 공개 사진(프론트 공개 파일 경로), file 은 해금 조건이 있는 비밀 사진(토큰 경로)
            boolean open = image.has("path");
            String url = open ? image.path("path").asString() : PORTRAIT_PATH.formatted(session.getId(), OpaqueIds.of(session.getSalt(), imageKey(raw, image)));
            out.add(new Image(no, url, open ? null : secretLabel(no), thumbUrl(session, image.path("thumb").asString(""), imageKey(raw, image) + "#thumb")));
        }
        return out;
    }

    /**
     * [3-4] 미리보기 주소 결정
     *
     * 값이 비면 null, "/" 로 시작하면 공개 경로 그대로, 그 외는 secret 폴더 파일이라 불투명 토큰 경로로 변환.
     */
    private String thumbUrl(GameSession session, String thumb, String tokenKey) {
        if (thumb.isBlank()) return null;
        if (thumb.startsWith("/")) return thumb;
        return PORTRAIT_PATH.formatted(session.getId(), OpaqueIds.of(session.getSalt(), tokenKey));
    }

    /** [3-2] 이미지 토큰의 원본 키 (캐릭터 id 와 이미지 id) */
    private static String imageKey(JsonNode raw, JsonNode image) {
        return raw.path("characterId").asString(raw.path("id").asString("")) + "#" + image.path("id").asString("");
    }

    /** [3-3] 항목 노출 여부 (Echo는 Alex일 때만, Quill는 만난 뒤에만) */
    private static boolean itemVisible(JsonNode raw, GateState g) {
        String characterId = raw.path("characterId").asString("");
        if ("quill".equals(characterId)) return g.has("QUILL_ENCOUNTERED");
        return !"echo".equals(characterId) || GateRules.echoGalleryVisible(g);
    }

    /**
     * [3-4] 일러스트 공개 조건 판정
     *
     * 형식: always, milestone:이름 (이름 여러 개는 | 로 이음, 하나라도 달성하면 공개), affinity:인물id:호감도 (그 인물의 호감도가 이 값 이상이면 공개).
     * 마일스톤은 서사에서 특정 사건이 일어났을 때 서버가 기록하는 값이고, 등장인물 목록에 이름이 있는지는 쓰지 않는다. 알 수 없는 형식은 잠금으로 본다.
     */
    private static boolean unlocked(String rule, GateState g) {
        if (rule.equals("always")) return true;
        if (rule.startsWith("milestone:")) {
            for (String name : rule.substring("milestone:".length()).split("\\|")) if (g.has(name.trim())) return true;
        }
        if (rule.startsWith("affinity:")) {
            String[] part = rule.split(":");
            if (part.length != 3) return false;
            try { return g.affinityOf(part[1].trim()) >= Double.parseDouble(part[2].trim()); } catch (NumberFormatException e) { return false; }
        }
        return false;
    }

    /**
     * [4] 엑스트라 인원 목록 조립 (TS ExtraNPCManual.tsx 표시 규칙, EXTRA_NPC_DATA 기준)
     *
     * Echo는 노출 조건 미충족 시 제외, Victor 사망 시 직업 대체.
     *
     * @param visibleCore 뷰에 노출된(마스킹 완료) coreData
     */
    public ArrayNode extraNpcs(GameSession session, GameState state, ArrayNode visibleCore) {
        try (dev.abandoned.aigame.game.PromptLanguage.Scope ignored = dev.abandoned.aigame.game.PromptLanguage.use(state.language())) {
            GateState g = ClientViewService.gate(session, state);
            JsonNode rules = data().galleryData().get("rules");
            boolean victorDead = g.has(GateRules.ROWAN_LOVER_DECEASED);
            double echoAffinity = g.affinityOf("echo");
            ArrayNode list = F.arrayNode();
            List<ObjectNode> npcSource = new java.util.ArrayList<>(data().extraNpcData());
            if (g.has("QUILL_ENCOUNTERED")) npcSource.addAll(data().hiddenNpcData());   // 만난 뒤에만 인물 매뉴얼에 나온다
            for (ObjectNode raw : npcSource) {
                String id = raw.path("id").asString("");
                boolean echo = id.equals("echo");
                if (echo && !GateRules.echoVisible(g)) continue;
                ObjectNode n = F.objectNode();
                for (String f : List.of("id", "name", "age", "gender", "tier", "job", "appearance", "cyberware")) n.set(f, raw.get(f).deepCopy());
                String appearanceAfter = data().appearanceAfterOf(id);
                if (appearanceAfter != null) n.put("appearance", appearanceAfter);   // 이 목록은 만난 뒤에만 나오므로 만난 뒤 외모
                String english = data().englishNameOf(id);
                if (english != null && CharacterNames.showsEnglishAside(state.language()) && !raw.path("name").asString("").toLowerCase(java.util.Locale.ROOT).contains(english.toLowerCase(java.util.Locale.ROOT))) n.put("englishName", english);
                if (english != null && CharacterNames.showsEnglishName(state.language())) n.put("displayName", english);   // 화면에 보일 이름 (name 은 식별자)
                String ageNote = data().ageNoteOf(id);
                if (ageNote != null) n.put("ageNote", ageNote);
                boolean unlocked = echo && (g.has(GateRules.ECHO_REVEALED) || echoAffinity >= 800);
                n.put("background", raw.path(echo && unlocked ? "hiddenBackground" : "background").asString());
                if (echo) {
                    // 매뉴얼 카드의 Echo는 가장 최근에 공개된 일러스트 (공개된 것이 없으면 이미지 없음)
                    for (JsonNode item : data().galleryData().path("items")) {
                        if (!"echo-portrait".equals(item.path("id").asString(""))) continue;
                        List<Image> shown = unlockedImages(session, g, item);
                        if (!shown.isEmpty()) n.put("imageUrl", shown.get(shown.size() - 1).url());
                    }
                }
                else if (id.equals("quill")) {
                    // 인물 카드의 Quill는 공개된 일러스트 중 가장 최근 것 (만난 뒤에만 이 목록에 들어온다)
                    for (JsonNode item : data().galleryData().path("items")) {
                        if (!"quill-portrait".equals(item.path("id").asString(""))) continue;
                        List<Image> shown = unlockedImages(session, g, item);
                        if (!shown.isEmpty()) n.put("imageUrl", shown.get(shown.size() - 1).url());
                    }
                }
                else if (raw.has("imageUrl")) n.set("imageUrl", raw.get("imageUrl").deepCopy());
                JsonNode live = null;
                for (JsonNode c : visibleCore) if (id.equals(c.path("id").asString(""))) { live = c; break; }
                boolean deceased = id.equals("victor") && victorDead;
                String liveJob = live == null ? "" : live.path("job").asString("");
                String liveTier = live == null ? "" : live.path("tier").asString("");
                n.put("displayJob", deceased ? rules.path("victorDeceasedJob").asString() : (!liveJob.isEmpty() ? liveJob : raw.path("job").asString()));
                n.put("displayTier", !liveTier.isEmpty() ? liveTier : raw.path("tier").asString());
                n.put("deceased", deceased);
                if (echo) {
                    ObjectNode e = n.putObject("echo");
                    e.put("unlocked", unlocked);
                    boolean hesitating = echoAffinity >= 600 && !g.has(GateRules.ECHO_REVEALED) && !unlocked;
                    if (hesitating) e.put("hesitation", rules.path("echoHesitation").asString()); else e.putNull("hesitation");
                }
                redact(n, g);
                list.add(n);
            }
            return list;
        }
    }

    /**
     * [5] 뷰 기준 핵심 등장인물 ID 목록
     *
     * 이름 잠금 상태의 Noa는 불투명 ID, Echo는 노출 조건 미충족 시 제외.
     */
    public ArrayNode coreIds(GameSession session, GameState state) {
        try (dev.abandoned.aigame.game.PromptLanguage.Scope ignored = dev.abandoned.aigame.game.PromptLanguage.use(state.language())) {
            GateState g = ClientViewService.gate(session, state);
            ArrayNode ids = F.arrayNode();
            for (ObjectNode c : data().coreLoreData()) {
                String id = c.path("id").asString("");
                if (id.equals("echo") && !GateRules.echoVisible(g)) continue;
                ids.add(id.equals("noa") && !GateRules.noaNameUnlocked(g) ? OpaqueIds.of(session.getSalt(), "noa") : id);
            }
            return ids;
        }
    }

    /**
     * [6] 이름 to ID 맵 조회 (구 NAME_TO_ID_MAP)
     *
     * 플레이어가 알 수 있는 이름만 포함.
     */
    public ObjectNode nameToId(GameSession session, GameState state) {
        try (dev.abandoned.aigame.game.PromptLanguage.Scope ignored = dev.abandoned.aigame.game.PromptLanguage.use(state.language())) {
            GateState g = ClientViewService.gate(session, state);
            ObjectNode map = F.objectNode();
            for (Map.Entry<String, String> e : data().nameToIdMap().entrySet()) {
                String id = e.getValue();
                if (id.equals("echo") && !GateRules.echoVisible(g)) continue;
                if (id.equals("noa") && !GateRules.noaNameUnlocked(g)) continue;
                map.put(e.getKey(), id);
            }
            return map;
        }
    }

    /**
     * [7] 시스템 매뉴얼 조회 (TS LoreCatalogue.tsx), 해당 변형만 반환
     *
     * 우선순위: Rowan 모드, Noa 모드, 기본 순. 문서 안 {{PLAYER_NAME}} 은 플레이어 이름으로 치환.
     */
    public ObjectNode manual(GameState state) {
        try (dev.abandoned.aigame.game.PromptLanguage.Scope ignored = dev.abandoned.aigame.game.PromptLanguage.use(state.language())) {
            String variant = state.rowanEasterEggActive() ? "ROWAN" : state.easterEggActive() ? "NOA" : "DEFAULT";
            ObjectNode out = (ObjectNode) data().manualData().get(variant).deepCopy();
            resolvePlayerName(out, shownName(state));
            return out;
        }
    }

    /**
     * [7-1] 글에 보일 플레이어 이름 (한국어는 입력한 이름, 다른 언어는 직접 입력한 영문 이름, 없으면 프리셋의 영문 이름, 없으면 입력한 이름)
     */
    private String shownName(GameState state) {
        String name = state.playerName();
        if (!CharacterNames.showsEnglishName(state.language())) return name;
        String own = state.profile().path("englishName").asString("");
        if (!own.isEmpty()) return own;
        String id = CharacterNames.idOf(name);
        String preset = id == null ? null : data().englishNameOf(id);
        return preset != null ? preset : name;
    }

    /**
     * [8] 노드 하위 모든 문자열의 {{PLAYER_NAME}} 재귀 치환
     */
    private static void resolvePlayerName(JsonNode node, String name) {
        if (node instanceof ObjectNode o) {
            for (Map.Entry<String, JsonNode> e : List.copyOf(o.properties())) {
                if (e.getValue().isString()) o.put(e.getKey(), KoreanJosa.resolve(e.getValue().stringValue().replace("{{PLAYER_NAME}}", name)));
                else resolvePlayerName(e.getValue(), name);
            }
        } else if (node instanceof ArrayNode a) {
            for (int i = 0; i < a.size(); i++) {
                JsonNode v = a.get(i);
                if (v.isString()) a.set(i, StringNode.valueOf(KoreanJosa.resolve(v.stringValue().replace("{{PLAYER_NAME}}", name))));
                else resolvePlayerName(v, name);
            }
        }
    }

    /**
     * [9] Rowan 평가 문구 조립 (TS NPCManual.tsx "[ ROWAN'S EVALUATION ]")
     *
     * 대상: Rowan 모드 중 Rowan를 제외한 핵심 여성 캐릭터. 키는 뷰 기준 캐릭터 ID.
     *
     * @param core 마스킹 전 원본 핵심 데이터 (구 클라이언트와 동일)
     */
    public ObjectNode rowanEvaluations(GameSession session, GameState state, ArrayNode core) {
        try (dev.abandoned.aigame.game.PromptLanguage.Scope ignored = dev.abandoned.aigame.game.PromptLanguage.use(state.language())) {
            GateState g = ClientViewService.gate(session, state);
            JsonNode texts = data().rowanEvaluations();
            List<String> extraIds = data().extraNpcData().stream().map(e -> e.path("id").asString("")).toList();
            ObjectNode out = F.objectNode();
            for (JsonNode c : core) {
                String id = c.path("id").asString("");
                if (extraIds.contains(id)) continue;                      // Victor, Dana, Echo는 별도 탭에서 표시
                String text = null;
                if (state.rowanEasterEggActive() && GenderText.isFemale(c.path("gender").asString("")) && !id.equals("rowan")) {
                    JsonNode fixed = texts.path("fixed").get(id);
                    if (fixed != null) text = fixed.asString();
                    else {
                        JsonNode random = texts.path("random");
                        text = "[ ROWAN'S EVALUATION ]\n" + random.get(c.path("name").asString("").length() % random.size()).asString();
                    }
                }
                if (text == null) continue;
                String key = id.equals("noa") && !GateRules.noaNameUnlocked(g) ? OpaqueIds.of(session.getSalt(), "noa") : id;
                out.put(key, ClientViewAssembler.text(text, g));
            }
            return out;
        }
    }

    private static final java.util.regex.Pattern ROWAN_LIKE = java.util.regex.Pattern.compile("rowan|Rowan|" + CharacterNames.JA_ROWAN, java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern NOA_LIKE = java.util.regex.Pattern.compile("noa|Noa|" + CharacterNames.JA_NOA, java.util.regex.Pattern.CASE_INSENSITIVE);
    // TS CharacterRegistryDisplay.tsx normalizeName 이식. (?U) 는 \s 를 JavaScript 처럼 유니코드 전체로 확장
    private static final java.util.regex.Pattern EDGE = java.util.regex.Pattern.compile("(?U)^[-*•_\\[\\s\\uFEFF]+|[-*•_\\]\\s\\uFEFF]+$");
    private static final java.util.regex.Pattern PARENS = java.util.regex.Pattern.compile("\\([^)]+\\)");

    /**
     * [10] 이름 정규화 (가장자리 기호 및 괄호 내용 및 공백 제거)
     */
    private static String normalizeName(String name) {
        String n = EDGE.matcher(name).replaceAll("");
        n = PARENS.matcher(n).replaceAll("");
        return n.replaceAll("(?U)[\\s\\uFEFF]", "").strip();
    }

    /**
     * [11] 원본 JS 롤링 해시 재현
     *
     * hash = c + ((hash << 5) - hash) 에서 시프트만 32비트로 동작하는 점을 유지할 것.
     */
    static long jsHash(String s) {
        long hash = 0;
        for (int i = 0; i < s.length(); i++) hash = s.charAt(i) + ((long) ((int) hash << 5) - hash);
        return hash;
    }

    /**
     * [12] 이름 해시 기준 문구 선택 (결정적)
     */
    private static String pick(JsonNode list, String name) {
        return list.get((int) (Math.abs(jsHash(name)) % list.size())).asString();
    }

    /**
     * [13] Rowan 모드의 다른 여성 캐릭터 험담 조립 (등록부는 TS CharacterRegistryDisplay.tsx, 세계관 로어는 LoreCatalogue.tsx)
     *
     * npc 는 뷰 기준 ID(없으면 이름), lore 는 로어 캐릭터 이름이 키. Rowan 모드가 아니면 둘 다 빈 객체.
     * Noa, 플레이어, Rowan, 노출 전 Echo는 제외.
     */
    public ObjectNode rowanInsults(GameSession session, GameState state, ArrayNode core) {
        try (dev.abandoned.aigame.game.PromptLanguage.Scope ignored = dev.abandoned.aigame.game.PromptLanguage.use(state.language())) {
            ObjectNode out = F.objectNode();
            ObjectNode npcs = out.putObject("npc");
            ObjectNode lore = out.putObject("lore");
            if (!state.rowanEasterEggActive()) return out;
            GateState g = ClientViewService.gate(session, state);
            JsonNode texts = data().rowanInsults();
            String playerNormalized = normalizeName(state.playerName());
            for (String list : List.of("npcs", "allEncounteredNPCs")) {
                for (JsonNode npc : state.status().path(list)) {
                    String id = npc.path("id").asString("");
                    String name = npc.path("name").asString("");
                    JsonNode entry = null;
                    for (JsonNode c : core) {
                        if (!id.isEmpty() ? id.equals(c.path("id").asString("")) : normalizeName(c.path("name").asString("")).equals(normalizeName(name))) { entry = c; break; }
                    }
                    boolean noa = id.equals("noa") || NOA_LIKE.matcher(name).find();
                    boolean player = id.equals("player") || normalizeName(name).equals(playerNormalized);
                    if (noa || player || ROWAN_LIKE.matcher(normalizeName(name)).find() || id.equals("rowan")) continue;
                    if ((id.equals("echo") || ECHO.matcher(name).find()) && !GateRules.echoVisible(g)) continue;
                    String gender = (entry != null ? entry.path("gender") : npc.path("gender")).asString("");
                    if (!GenderText.isFemale(gender)) continue;
                    String hashed = entry != null ? entry.path("name").asString("") : name;
                    npcs.put(id.isEmpty() ? name : id, pick(texts.get("registry"), hashed));
                }
            }
            for (JsonNode c : data().legacyLoreData().path("characters")) {
                String gender = c.path("gender").asString("");
                if (GenderText.isFemale(gender)) lore.put(c.path("name").asString(""), loreInsult(texts, c.path("name").asString("")));
            }
            return out;
        }
    }

    /**
     * [14] 로어 캐릭터 험담 선택 (TS LoreCatalogue.tsx getRowanInsult)
     *
     * 개별 문구(specific) 우선, 없으면 이름 해시로 선택.
     */
    static String loreInsult(JsonNode texts, String name) {
        for (Map.Entry<String, JsonNode> e : texts.get("specific").properties()) {
            if (name.contains(e.getKey()) || e.getKey().contains(name.split(" \\(", -1)[0])) return e.getValue().asString();
        }
        return pick(texts.get("lore"), name);
    }

    private static final java.util.regex.Pattern ECHO = java.util.regex.Pattern.compile("(?:(?<![가-힣A-Za-z])(?:Echo|Echo|ECHO|echo)(?![A-Za-z])|" + CharacterNames.JA_ECHO + ")");

    // 플레이어블 캐릭터 이름 여부 (구 클라이언트 isCustomProfile 의 부정)
    public boolean isPresetName(String name) {
        return InitialStateFactory.isPresetName(data, name);
    }

    /**
     * [15] 노드 내 모든 문자열 마스킹 (재귀)
     *
     * 다른 캐릭터 로어에도 숨김 캐릭터가 언급되므로 모든 텍스트를 마스킹. id, imageUrl, characterId, topCategory 는 제외.
     */
    private static void redact(ObjectNode node, GateState g) {
        for (Map.Entry<String, JsonNode> e : List.copyOf(node.properties())) {
            String key = e.getKey();
            JsonNode v = e.getValue();
            if (key.equals("id") || key.equals("imageUrl") || key.equals("thumbUrl") || key.equals("characterId") || key.equals("topCategory")) continue;
            // 이름이 잠겨 있어도 코드네임은 댓글 작성자로 노출 유지
            if (key.equals("author") && v.isString() && v.stringValue().equals(ClientViewAssembler.CODENAME) && ClientViewAssembler.codenameVisible(g)) continue;
            if (v.isString()) node.put(key, ClientViewAssembler.text(v.stringValue(), g));
            else redactValue(v, g);
        }
    }

    /**
     * [16] 객체/배열 값의 마스킹 재귀 분기
     */
    private static void redactValue(JsonNode v, GateState g) {
        if (v instanceof ObjectNode o) redact(o, g);
        else if (v instanceof ArrayNode a) {
            for (int i = 0; i < a.size(); i++) {
                JsonNode x = a.get(i);
                if (x.isString()) a.set(i, StringNode.valueOf(ClientViewAssembler.text(x.stringValue(), g)));
                else redactValue(x, g);
            }
        }
    }
}
