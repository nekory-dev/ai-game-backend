package dev.abandoned.aigame.game;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 게임 정적 데이터 구현체. 기동 시 resources/game/ko 에서 한 번만 로드 (다른 언어는 resources/game/{언어} 의 파일이 우선).
 * 캐릭터와 프리셋은 마크다운(characters 폴더의 md 파일, presets.md), 나머지는 JSON.
 * 데이터 파일은 원본 constants.ts 에서 한 번 추출한 것이며 이후 파일을 직접 수정한다 (원본 구현은 저장소에서 제거됨).
 */
@Component
public class ClasspathGameData implements GameData {
    private static final String DEFAULT_LANGUAGE = "ko";
    private static final java.util.regex.Pattern LANGUAGE_CODE = java.util.regex.Pattern.compile("[a-z]{2,8}");

    /** 한국어 원본 묶음 (언어 묶음이 자기 자신을 가리킬 때 쓰는 기준) */
    private final ClasspathGameData root;
    private final String language;
    private final ClassLoader charactersBase;
    private final ClassLoader jsonBase;
    /** 언어별 묶음 보관 (처음 요청할 때 한 번만 읽음) */
    private final Map<String, ClasspathGameData> byLanguage = new java.util.concurrent.ConcurrentHashMap<>();
    private final ObjectNode meta;
    private final ObjectNode lore;
    private final dev.abandoned.aigame.game.markdown.GameCharacters characters;
    private final ObjectNode storySecrets;
    private final ObjectNode gallery;
    private final ObjectNode manual;
    private final ObjectNode rowanEvaluations;
    private final ObjectNode rowanInsults;
    private final LinkedHashMap<String, String> nameToIdMap = new LinkedHashMap<>();
    private final List<ObjectNode> coreLoreData = new ArrayList<>();
    private final List<ObjectNode> extraNpcData = new ArrayList<>();
    private final List<ObjectNode> hiddenNpcData = new ArrayList<>();
    private final List<ObjectNode> hiddenCoreData = new ArrayList<>();
    private final java.util.Map<String, ObjectNode> looks = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, String> englishNames = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, String> kanjiNames = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, String> ageNotes = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, String> secretNotes = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, String> appearancesAfter = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, ObjectNode> looksAfter = new java.util.LinkedHashMap<>();
    private final List<ObjectNode> coreLoreTemplate = new ArrayList<>();

    public ClasspathGameData() {
        this(ClasspathGameData.class.getClassLoader());
    }

    /**
     * [1] 정적 데이터 전체 로드 및 이름/로어 목록 초기화
     *
     * <p>기동 시 한 번만 호출. 리소스 누락 또는 파싱 실패 시 기동 중단.
     *
     * @param charactersLoader 캐릭터/프리셋(마크다운)을 읽을 클래스로더 (테스트는 고정 사본 주입)
     */
    public ClasspathGameData(ClassLoader charactersLoader) {
        this(charactersLoader, ClasspathGameData.class.getClassLoader(), DEFAULT_LANGUAGE, null);
    }

    /**
     * [1-1] 언어 묶음 로드 (lang 이 기본 언어가 아니면 game/{lang}/ 의 파일을 먼저 읽고 없는 파일은 한국어 원본)
     *
     * @param root 한국어 원본 묶음 (null 이면 자기 자신이 원본)
     */
    private ClasspathGameData(ClassLoader charactersLoader, ClassLoader jsonLoader, String lang, ClasspathGameData root) {
        this.root = root == null ? this : root;
        this.language = lang;
        this.charactersBase = charactersLoader;
        this.jsonBase = jsonLoader;
        // 한국어 묶음도 game/ko/ 를 읽도록 같은 로더로 감싼다 (코드는 항상 game/파일 경로로 읽음)
        ClassLoader chars = new LanguageResources(charactersLoader, lang);
        ClassLoader json = new LanguageResources(jsonLoader, lang);
        ObjectMapper mapper = JsonMapper.builder().build();
        this.meta = read(mapper, json, "game/meta.json");
        this.lore = read(mapper, json, "game/lore.json");
        // 캐릭터와 프리셋은 마크다운에서 로드
        this.characters = dev.abandoned.aigame.game.markdown.GameCharacters.load(chars);
        this.storySecrets = read(mapper, json, "game/story-secrets.json");
        this.gallery = read(mapper, json, "game/gallery.json");
        this.manual = read(mapper, json, "game/manual.json");
        this.rowanEvaluations = read(mapper, json, "game/rowan-evaluations.json");
        this.rowanInsults = read(mapper, json, "game/rowan-insults.json");
        meta.get("nameToIdMap").properties().forEach(e -> nameToIdMap.put(e.getKey(), e.getValue().asString()));
        coreLoreData.addAll(characters.coreLoreData());
        extraNpcData.addAll(characters.extra());
        hiddenNpcData.addAll(characters.hidden());
        hiddenCoreData.addAll(characters.hiddenCore());
        characters.looks().forEach((id, look) -> looks.put(id, relabelLook(look)));
        englishNames.putAll(characters.englishNames());
        kanjiNames.putAll(characters.kanjiNames());
        ageNotes.putAll(characters.ageNotes());
        secretNotes.putAll(characters.secretNotes());
        appearancesAfter.putAll(characters.appearancesAfter());
        characters.looksAfter().forEach((id, look) -> looksAfter.put(id, relabelLook(look)));
        coreLoreTemplate.addAll(characters.template());
    }

    /**
     * [1-3] 외형 칸 이름을 게임 언어로 바꾼다 (meta.json 의 lookLabels, 없으면 한국어 칸 이름 그대로)
     *
     * 인물 파일의 외형 칸 이름(키, 몸무게, 머리색, 눈색, 기타)은 읽는 규칙이라 한국어로 두고, 프롬프트와 화면에 나가는 이름만 바꾼다.
     */
    private ObjectNode relabelLook(ObjectNode look) {
        JsonNode labels = meta.path("lookLabels");
        if (!labels.isObject()) return look;
        ObjectNode out = look.objectNode();
        look.properties().forEach(e -> out.set(labels.path(e.getKey()).asString(e.getKey()), e.getValue()));
        return out;
    }

    /**
     * [2] 클래스패스 JSON 리소스를 ObjectNode 로 로드
     *
     * @param path 클래스패스 기준 리소스 경로
     * @throws IllegalStateException 리소스 없음 또는 읽기 실패 시 발생
     */
    private static ObjectNode read(ObjectMapper mapper, ClassLoader loader, String path) {
        try (InputStream in = loader.getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("Missing resource " + path);
            return (ObjectNode) mapper.readTree(in);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + path, e);
        }
    }

    /**
     * [1-2] 게임 언어의 데이터 묶음 조회 (기본 언어, 없는 값, 형식이 틀린 값은 한국어 원본)
     */
    @Override
    public GameData forLanguage(String lang) {
        String code = lang == null ? DEFAULT_LANGUAGE : lang.trim().toLowerCase();
        if (code.equals(DEFAULT_LANGUAGE) || !LANGUAGE_CODE.matcher(code).matches()) return root;
        return root.byLanguage.computeIfAbsent(code, c -> new ClasspathGameData(root.charactersBase, root.jsonBase, c, root));
    }

    @Override
    public String language() { return language; }

    @Override
    public String kanjiNameOf(String id) { return kanjiNames.get(id); }

    @Override
    public String memoryRecoveryHeader() { return meta.path("promptTexts").path("memoryRecoveryHeader").asString(GameData.super.memoryRecoveryHeader()); }

    @Override
    public String echoErasedRecord() { return meta.path("promptTexts").path("echoErasedRecord").asString(GameData.super.echoErasedRecord()); }

    @Override
    public String noRelationsText() { return meta.path("promptTexts").path("noRelations").asString(GameData.super.noRelationsText()); }

    @Override
    public String narrativeModel() { return meta.get("narrativeModel").asString(); }
    @Override
    public String statusModel() { return meta.get("statusModel").asString(); }
    @Override
    public String neuralLinkStatusHeader() { return meta.get("neuralLinkStatusHeader").asString(); }
    @Override
    public String rowanPromotedBackground() { return meta.get("rowanPromotedBackground").asString(); }
    @Override
    public String rowanPromotedRelation() { return meta.get("rowanPromotedRelation").asString(); }

    /**
     * [3] 출처별 마일스톤 문구 조회
     *
     * <p>출처명 + "Milestones" 키를 찾고, 없으면 빈 맵 반환. 키는 호감도 기준값 오름차순.
     *
     * @param source 출처 (대소문자 무관)
     */
    @Override
    public java.util.SortedMap<Integer, String> milestoneMessages(String source) {
        JsonNode node = storySecrets.get(source.toLowerCase(java.util.Locale.ROOT) + "Milestones");
        java.util.TreeMap<Integer, String> out = new java.util.TreeMap<>();
        if (node != null) node.properties().forEach(e -> out.put(Integer.parseInt(e.getKey()), e.getValue().asString()));
        return out;
    }

    @Override
    public String rowanWarningText() { return storySecrets.get("rowanWarningText").asString(); }

    @Override
    public List<String> rowanInputWarnings() { return strings(storySecrets.get("rowanInputWarnings")); }

    @Override
    public List<String> forbiddenNoaTerms() { return strings(storySecrets.get("forbiddenNoaTerms")); }

    /**
     * [4] JSON 배열을 문자열 목록으로 변환
     */
    private static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asString()));
        return out;
    }

    @Override
    public LinkedHashMap<String, String> nameToIdMap() { return nameToIdMap; }

    @Override
    public List<ObjectNode> coreLoreData() { return coreLoreData; }

    @Override
    public List<ObjectNode> extraNpcData() { return extraNpcData; }

    /** 미공개 인물 (만나기 전에는 어떤 목록에도 합치지 않는다). 만남이 확정된 세션에서만 쓴다 */
    @Override
    public List<ObjectNode> hiddenNpcData() { return hiddenNpcData; }

    @Override
    public List<ObjectNode> hiddenCoreData() { return hiddenCoreData; }

    @Override
    public ObjectNode lookOf(String id) { return looks.get(id); }

    @Override
    public String englishNameOf(String id) { return englishNames.get(id); }

    @Override
    public String ageNoteOf(String id) { return ageNotes.get(id); }

    @Override
    public String secretNoteOf(String id) { return secretNotes.get(id); }

    @Override
    public String appearanceAfterOf(String id) { return appearancesAfter.get(id); }

    @Override
    public ObjectNode lookAfterOf(String id) { return looksAfter.get(id); }

    @Override
    public List<ObjectNode> coreLoreTemplate() { return coreLoreTemplate; }

    @Override
    public JsonNode presetCharacters() { return characters.presets(); }

    @Override
    public JsonNode legacyLoreData() { return lore.get("legacyLoreData"); }
    @Override
    public JsonNode orphanageLore() { return lore.get("orphanageLore"); }
    @Override
    public JsonNode famLore() { return lore.get("famLore"); }
    @Override
    public JsonNode cpSystemManualLore() { return lore.get("cpSystemManualLore"); }

    @Override
    public JsonNode galleryData() { return gallery; }

    @Override
    public JsonNode manualData() { return manual; }

    @Override
    public JsonNode rowanEvaluations() { return rowanEvaluations; }

    @Override
    public JsonNode rowanInsults() { return rowanInsults; }

    /**
     * [5] 숨김 캐릭터 초상화 바이트 조회
     *
     * <p>noa, echo 만 허용. classpath 의 secret 폴더에서 읽는다.
     *
     * @param id 캐릭터 id ("noa" 또는 "echo")
     * @throws IllegalArgumentException 허용되지 않은 id 일 때 발생
     * @throws IllegalStateException 파일 없음 또는 읽기 실패 시 발생
     */
    @Override
    public byte[] secretImage(String file) {
        boolean declared = false;
        for (JsonNode item : galleryData().path("items")) {
            if (file.equals(item.path("thumb").asString(""))) declared = true;
            for (JsonNode image : item.path("images")) {
                if (file.equals(image.path("file").asString("")) || file.equals(image.path("thumb").asString(""))) declared = true;
            }
        }
        if (!declared) throw new IllegalArgumentException("Undeclared secret image " + file);
        try (InputStream in = ClasspathGameData.class.getClassLoader().getResourceAsStream("secret/" + file)) {
            if (in == null) throw new IllegalStateException("Missing secret image " + file);
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read secret image " + file, e);
        }
    }

    @Override
    public byte[] portrait(String id) {
        if (!id.equals("noa") && !id.equals("echo")) throw new IllegalArgumentException("No portrait for " + id);
        try (InputStream in = ClasspathGameData.class.getClassLoader().getResourceAsStream("secret/" + id + ".jpg")) {
            if (in == null) throw new IllegalStateException("Missing portrait " + id);
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read portrait " + id, e);
        }
    }
}
