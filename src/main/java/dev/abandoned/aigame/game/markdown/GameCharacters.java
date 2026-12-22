package dev.abandoned.aigame.game.markdown;

import dev.abandoned.aigame.game.markdown.GameMarkdown.MarkdownException;
import dev.abandoned.aigame.game.markdown.GameMarkdown.Record;
import dev.abandoned.aigame.game.markdown.GameMarkdown.Value;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 캐릭터와 시작 프리셋 로더. resources/game/ko 의 characters 폴더 md 파일들과 presets.md 를 서버 기동 시 한 번 읽는다.
 * 캐릭터는 한 번만 작성하고 게임이 쓰는 목록을 여기서 파생한다: 핵심 인물(template), 외부 인물(extra),
 * 코어 DB(핵심 + 외부 인물을 코어 형태로 변환, 외부 인물에 없는 칸은 characters/index.md 의 기본값 사용).
 */
public final class GameCharacters {
    private static final JsonNodeFactory F = JsonMapper.builder().build().getNodeFactory();

    /** 마크다운 칸 이름 -> 데이터 키. */
    private static final Map<String, String> KEYS = Map.ofEntries(
            Map.entry("id", "id"), Map.entry("이름", "name"), Map.entry("칭호", "title"), Map.entry("나이", "age"),
            Map.entry("성별", "gender"), Map.entry("티어", "tier"), Map.entry("출신", "origin"), Map.entry("직업", "job"),
            Map.entry("관계", "relation"), Map.entry("호칭", "callSign"), Map.entry("외모", "appearance"),
            Map.entry("성격", "personality"), Map.entry("장비", "gear"), Map.entry("배경", "background"),
            Map.entry("사이버웨어", "cyberware"), Map.entry("숨은 배경", "hiddenBackground"), Map.entry("이미지", "imageUrl"),
            Map.entry("초기 티어", "initialTier"), Map.entry("외형", "look"),
            Map.entry("영문 이름", "englishName"), Map.entry("나이 비고", "ageNote"), Map.entry("비밀 설정", "secretNote"), Map.entry("만난 뒤 외모", "appearanceAfter"), Map.entry("만난 뒤 외형", "lookAfter"), Map.entry("한자 이름", "kanjiName"));
    private static final java.util.Set<String> NUMBERS = java.util.Set.of("initialTier");
    private static final String INDEX = "game/characters/index.md";
    private static final String PRESETS = "game/presets.md";

    private final List<ObjectNode> template;
    private final List<ObjectNode> extra;
    private final List<ObjectNode> coreLoreData;
    private final List<ObjectNode> hidden;
    private final Map<String, ObjectNode> looks;
    private final Map<String, String> englishNames;
    private final Map<String, String> kanjiNames;
    private final Map<String, String> ageNotes;
    private final Map<String, String> appearancesAfter;
    private final Map<String, ObjectNode> looksAfter;
    private final Map<String, String> secretNotes;
    private final List<ObjectNode> hiddenCore;
    private final ArrayNode presets;

    private GameCharacters(List<ObjectNode> template, List<ObjectNode> extra, List<ObjectNode> coreLoreData, List<ObjectNode> hidden, List<ObjectNode> hiddenCore, Map<String, ObjectNode> looks, Map<String, String> englishNames, Map<String, String> kanjiNames, Map<String, String> ageNotes, Map<String, String> appearancesAfter, Map<String, ObjectNode> looksAfter, Map<String, String> secretNotes, ArrayNode presets) {
        this.template = template;
        this.extra = extra;
        this.coreLoreData = coreLoreData;
        this.hidden = hidden;
        this.hiddenCore = hiddenCore;
        this.looks = looks;
        this.englishNames = englishNames;
        this.kanjiNames = kanjiNames;
        this.ageNotes = ageNotes;
        this.appearancesAfter = appearancesAfter;
        this.looksAfter = looksAfter;
        this.secretNotes = secretNotes;
        this.presets = presets;
    }

    /** 핵심 인물 목록. */
    public List<ObjectNode> template() { return template; }
    /** 외부 인물 목록. */
    public List<ObjectNode> extra() { return extra; }
    /** 코어 DB: 핵심 인물 + 코어 형태로 변환한 외부 인물. */
    public List<ObjectNode> coreLoreData() { return coreLoreData; }

    /** 미공개 인물(외부 인물 형식). 핵심 목록, 외부 목록, 프롬프트, 화면 어디에도 합쳐지지 않는다. */
    public List<ObjectNode> hidden() { return hidden; }

    /** 인물 id -> 외형 (키, 몸무게, 머리색, 눈색, 기타). 프롬프트와 갤러리에만 쓰며 인물 데이터에는 넣지 않는다. */
    public Map<String, ObjectNode> looks() { return looks; }

    /** 인물 id -> 영문 이름. 화면의 보조 표기와 영문 별칭에만 쓰며 인물 데이터와 AI 프롬프트에는 넣지 않는다. */
    public Map<String, String> englishNames() { return englishNames; }

    /** 인물 id -> 한자 이름 (일본어 인물 도감에만 보이는 표기). 인물 데이터와 AI 프롬프트, 서사에는 넣지 않는다. */
    public Map<String, String> kanjiNames() { return kanjiNames; }

    /** 인물 id -> 나이 비고 (예: 14세에 사망 처리됨). 나이 칸은 숫자와 세만 두고 설명은 여기에 둔다. */
    public Map<String, String> ageNotes() { return ageNotes; }

    /** 인물 id -> 만난 뒤의 외모 (예: Echo는 만나기 전에는 부드러운 피부, 등장하면 금속 질감). 인물 데이터에는 넣지 않는다. */
    public Map<String, String> appearancesAfter() { return appearancesAfter; }

    /** 인물 id -> 만난 뒤의 외형 (Echo: 전뇌화 전과 후의 몸무게가 다름). 프롬프트와 갤러리에만 쓴다. */
    public Map<String, ObjectNode> looksAfter() { return looksAfter; }

    /** 인물 id -> 비밀 설정 (AI 프롬프트에만 쓴다). 인물 데이터에 넣지 않으므로 화면과 저장된 상태로 나가는 길이 없다. */
    public Map<String, String> secretNotes() { return secretNotes; }

    /** 미공개 인물의 코어 DB 형식 (만남 시 세션의 핵심 데이터에 합칠 때만 쓴다). */
    public List<ObjectNode> hiddenCore() { return hiddenCore; }
    /** 시작 시 선택 가능한 프리셋 캐릭터. */
    public ArrayNode presets() { return presets; }

    /**
     * [1] 캐릭터, 프리셋 마크다운 로드 및 파생 목록 생성
     *
     * <p>index.md 의 id 순서대로 읽는다. 외부 인물은 코어 형태로 변환해 핵심 인물 뒤에 붙인다.
     *
     * @param loader 마크다운 리소스를 읽을 클래스로더
     * @throws GameMarkdown.MarkdownException 형식 오류 시 발생
     */
    public static GameCharacters load(ClassLoader loader) {
        Index index = readIndex(loader);
        Map<String, ObjectNode> looks = new LinkedHashMap<>();
        Map<String, String> englishNames = new LinkedHashMap<>();
        Map<String, String> kanjiNames = new LinkedHashMap<>();
        Map<String, String> ageNotes = new LinkedHashMap<>();
        Map<String, String> appearancesAfter = new LinkedHashMap<>();
        Map<String, ObjectNode> looksAfter = new LinkedHashMap<>();
        Map<String, String> secretNotes = new LinkedHashMap<>();
        List<ObjectNode> template = new ArrayList<>();
        List<ObjectNode> extra = new ArrayList<>();
        for (String id : index.main()) template.add(takeSideFields(readCharacter(loader, id), looks, englishNames, kanjiNames, ageNotes, appearancesAfter, looksAfter, secretNotes));
        for (String id : index.extra()) extra.add(takeSideFields(readCharacter(loader, id), looks, englishNames, kanjiNames, ageNotes, appearancesAfter, looksAfter, secretNotes));
        List<ObjectNode> core = new ArrayList<>();
        for (ObjectNode t : template) core.add(t.deepCopy());
        for (ObjectNode e : extra) core.add(asCore(e, index));
        List<ObjectNode> hidden = new ArrayList<>();
        List<ObjectNode> hiddenCore = new ArrayList<>();
        for (String id : index.hidden()) {
            ObjectNode h = takeSideFields(readCharacter(loader, id), looks, englishNames, kanjiNames, ageNotes, appearancesAfter, looksAfter, secretNotes);
            hiddenCore.add(asCore(h, index));   // 외부 인물과 같은 필수 칸 검증, 만남 시 쓸 코어 형식
            hidden.add(h);
        }
        ArrayNode presets = F.arrayNode();
        for (Record r : GameMarkdown.parseRecords(PRESETS, read(loader, PRESETS))) presets.add(toNode(PRESETS, r));
        validateEnglishNames(englishNames, template, extra, hidden);
        return new GameCharacters(template, extra, core, hidden, hiddenCore, looks, englishNames, kanjiNames, ageNotes, appearancesAfter, looksAfter, secretNotes, presets);
    }

    // ------------------------------------------------------------------ 인덱스

    private record Index(List<String> main, List<String> extra, List<String> hidden, Map<String, String> defaults) {}

    /**
     * [2] characters/index.md 파싱
     *
     * <p>제목은 핵심 인물, 외부 인물, 미공개 인물, 외부 인물 기본값만 허용. 기본값에 title, origin, relation, personality 필수.
     *
     * @throws GameMarkdown.MarkdownException 알 수 없는 제목/칸, 형식 오류, 필수 기본값 누락, 핵심 인물 없음 시 발생
     */
    private static Index readIndex(ClassLoader loader) {
        String[] lines = GameMarkdown.normalize(read(loader, INDEX)).split("\n", -1);
        List<String> main = new ArrayList<>();
        List<String> extra = new ArrayList<>();
        List<String> hidden = new ArrayList<>();
        Map<String, String> defaults = new LinkedHashMap<>();
        String group = null;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.isBlank() || line.startsWith(">") || line.startsWith("# ")) continue;
            if (line.startsWith("## ")) {
                group = line.substring(3).strip();
                if (!group.equals("핵심 인물") && !group.equals("외부 인물") && !group.equals("미공개 인물") && !group.equals("외부 인물 기본값")) {
                    throw new MarkdownException(INDEX, i + 1, "알 수 없는 제목이에요 (핵심 인물 / 외부 인물 / 미공개 인물 / 외부 인물 기본값): " + group);
                }
                continue;
            }
            if (group == null) throw new MarkdownException(INDEX, i + 1, "'## 제목' 아래에 써야 해요: " + line);
            if (group.equals("외부 인물 기본값")) {
                int colon = line.indexOf(':');
                if (colon < 0) throw new MarkdownException(INDEX, i + 1, "'칸 이름: 값' 형태가 아니에요: " + line);
                String key = KEYS.get(line.substring(0, colon).strip());
                if (key == null) throw new MarkdownException(INDEX, i + 1, "알 수 없는 칸이에요: " + line.substring(0, colon).strip());
                defaults.put(key, line.substring(colon + 1).strip());
            } else if (line.startsWith("- ")) {
                (group.equals("핵심 인물") ? main : group.equals("미공개 인물") ? hidden : extra).add(line.substring(2).strip());
            } else {
                throw new MarkdownException(INDEX, i + 1, "'- id' 형태가 아니에요: " + line);
            }
        }
        for (String key : List.of("title", "origin", "relation", "personality")) {
            if (!defaults.containsKey(key)) throw new MarkdownException(INDEX, 0, "'외부 인물 기본값'에 칸이 없어요: " + key);
        }
        if (main.isEmpty()) throw new MarkdownException(INDEX, 0, "핵심 인물이 하나도 없어요");
        return new Index(main, extra, hidden, defaults);
    }

    // ------------------------------------------------------------------ 캐릭터와 프리셋

    /**
     * [3] 캐릭터 파일 한 개 로드
     *
     * <p>파일 하나에 한 명만 허용. id 칸은 파일 이름과 같아야 한다.
     *
     * @param id 캐릭터 id (파일 이름)
     * @throws GameMarkdown.MarkdownException 복수 캐릭터 또는 id 불일치 시 발생
     */
    private static ObjectNode readCharacter(ClassLoader loader, String id) {
        String path = "game/characters/" + id + ".md";
        List<Record> records = GameMarkdown.parseRecords(path, read(loader, path));
        if (records.size() != 1) throw new MarkdownException(path, records.get(1).line(), "한 파일에는 한 명만 쓸 수 있어요");
        ObjectNode node = toNode(path, records.get(0));
        if (!id.equals(node.path("id").asString(""))) {
            throw new MarkdownException(path, 0, "'id:'가 파일 이름(" + id + ")과 달라요: " + node.path("id").asString(""));
        }
        return node;
    }

    private static final java.util.regex.Pattern ENGLISH_NAME = java.util.regex.Pattern.compile("[A-Za-z][A-Za-z'-]{0,31}");

    /**
     * 외형, 영문 이름, 나이 비고를 인물 데이터에서 떼어 id 별 목록에 모은다.
     * 인물 데이터는 AI 의 상태 JSON 과 화면으로 그대로 흘러가므로 값 칸에 설명이나 부가 정보를 섞지 않는다.
     *
     * @throws GameMarkdown.MarkdownException 영문 이름이 영문자 한 단어가 아니거나 나이 비고가 비어 있을 때 발생
     */
    private static ObjectNode takeSideFields(ObjectNode node, Map<String, ObjectNode> looks, Map<String, String> englishNames, Map<String, String> kanjiNames, Map<String, String> ageNotes, Map<String, String> appearancesAfter, Map<String, ObjectNode> looksAfter, Map<String, String> secretNotes) {
        String id = node.path("id").asString("");
        String path = "game/characters/" + id + ".md";
        JsonNode look = node.remove("look");
        if (look instanceof ObjectNode o) looks.put(id, o);
        JsonNode english = node.remove("englishName");
        if (english != null) {
            String value = english.asString("").strip();
            if (!ENGLISH_NAME.matcher(value).matches()) throw new MarkdownException(path, 0, "'영문 이름'은 영문자 한 단어여야 해요: " + value);
            englishNames.put(id, value);
        }
        JsonNode kanji = node.remove("kanjiName");
        if (kanji != null && !kanji.asString("").isBlank()) kanjiNames.put(id, kanji.asString().strip());
        JsonNode lookAfter = node.remove("lookAfter");
        if (lookAfter instanceof ObjectNode o) looksAfter.put(id, o);
        JsonNode after = node.remove("appearanceAfter");
        if (after != null) {
            if (after.asString("").isBlank()) throw new MarkdownException(path, 0, "'만난 뒤 외모'가 비어 있어요");
            appearancesAfter.put(id, after.asString().strip());
        }
        JsonNode secret = node.remove("secretNote");
        if (secret != null) {
            if (secret.asString("").isBlank()) throw new MarkdownException(path, 0, "'비밀 설정'이 비어 있어요");
            secretNotes.put(id, secret.asString().strip());
        }
        JsonNode note = node.remove("ageNote");
        if (note != null) {
            if (note.asString("").isBlank()) throw new MarkdownException(path, 0, "'나이 비고'가 비어 있어요");
            ageNotes.put(id, note.asString().strip());
        }
        return node;
    }

    /** 영문 이름은 인물끼리 겹치면 안 된다 (영문 별칭으로 인물을 찾기 때문). */
    private static void validateEnglishNames(Map<String, String> englishNames, List<ObjectNode> template, List<ObjectNode> extra, List<ObjectNode> hidden) {
        Map<String, String> seen = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : englishNames.entrySet()) {
            String other = seen.put(e.getValue().toLowerCase(java.util.Locale.ROOT), e.getKey());
            if (other != null) throw new MarkdownException("game/characters/" + e.getKey() + ".md", 0, "'영문 이름'이 다른 인물(" + other + ")과 겹쳐요: " + e.getValue());
        }
    }

    /** 외형 JSON 의 칸 (모두 필수, 해당 사항이 없는 칸은 "없음" 으로 적는다) */
    private static final List<String> LOOK_KEYS = List.of("키", "몸무게", "머리색", "눈색", "기타");

    /**
     * [3-1] 외형 JSON 파싱과 검증
     *
     * @throws GameMarkdown.MarkdownException JSON 형식 오류, 알 수 없는 칸, 필수 칸 누락, 문자열이 아니거나 빈 값일 때 발생
     */
    static ObjectNode parseLook(String source, int line, String text) {
        JsonNode parsed;
        try {
            parsed = JsonMapper.builder().build().readTree(text);
        } catch (RuntimeException e) {
            throw new MarkdownException(source, line, "'외형'은 JSON 이어야 해요: " + e.getMessage());
        }
        if (!(parsed instanceof ObjectNode obj)) throw new MarkdownException(source, line, "'외형'은 { } 객체여야 해요");
        ObjectNode out = F.objectNode();
        for (String key : LOOK_KEYS) {
            JsonNode v = obj.get(key);
            if (v == null) {
                throw new MarkdownException(source, line, "'외형'에 칸이 없어요 (없으면 '없음' 이라고 적어요): " + key);
            }
            if (!v.isString() || v.stringValue().isBlank()) throw new MarkdownException(source, line, "'외형'의 '" + key + "'은(는) 비어 있지 않은 글자여야 해요");
            out.put(key, v.stringValue().strip());
        }
        for (String key : obj.propertyNames()) {
            if (!LOOK_KEYS.contains(key)) throw new MarkdownException(source, line, "'외형'에 알 수 없는 칸이 있어요 (" + String.join(", ", LOOK_KEYS) + "): " + key);
        }
        return out;
    }

    /**
     * [4] 레코드를 ObjectNode 로 변환
     *
     * <p>칸 이름을 데이터 키로 매핑. 숫자 칸(initialTier)은 정수로 저장.
     *
     * @throws GameMarkdown.MarkdownException 알 수 없는 칸 또는 숫자 변환 실패 시 발생
     */
    private static ObjectNode toNode(String source, Record record) {
        ObjectNode node = F.objectNode();
        for (Map.Entry<String, Value> entry : record.values().entrySet()) {
            String key = KEYS.get(entry.getKey());
            Value value = entry.getValue();
            if (key == null) throw new MarkdownException(source, value.line(), "알 수 없는 칸이에요: " + entry.getKey());
            if (key.equals("look") || key.equals("lookAfter")) {
                node.set(key, parseLook(source, value.line(), value.text()));
            } else if (NUMBERS.contains(key)) {
                try {
                    node.put(key, Integer.parseInt(value.text()));
                } catch (NumberFormatException e) {
                    throw new MarkdownException(source, value.line(), "'" + entry.getKey() + "'은(는) 숫자여야 해요: " + value.text());
                }
            } else {
                node.put(key, value.text());
            }
        }
        return node;
    }

    /**
     * [5] 외부 인물을 코어 DB 형태로 변환
     *
     * <p>코어 필드 순서 유지. cyberware 는 gear 로 옮기고, title, origin, relation, personality 는 index 기본값 사용.
     */
    private static ObjectNode asCore(ObjectNode e, Index index) {
        String id = e.path("id").asString("");
        ObjectNode core = F.objectNode();
        core.put("id", id);
        core.put("name", need(e, "name", id));
        core.put("title", index.defaults().get("title"));
        core.put("age", need(e, "age", id));
        core.put("gender", need(e, "gender", id));
        core.put("tier", need(e, "tier", id));
        core.put("origin", index.defaults().get("origin"));
        core.put("job", need(e, "job", id));
        core.put("relation", index.defaults().get("relation"));
        core.put("appearance", need(e, "appearance", id));
        core.put("gear", need(e, "cyberware", id));
        core.put("personality", index.defaults().get("personality"));
        core.put("background", need(e, "background", id));
        return core;
    }

    /**
     * [6] 필수 칸 값 조회
     *
     * @throws GameMarkdown.MarkdownException 칸이 없을 때 발생
     */
    private static String need(ObjectNode node, String key, String id) {
        if (!node.has(key)) throw new MarkdownException("game/characters/" + id + ".md", 0, "외부 인물에게 필요한 칸이 없어요: " + key);
        return node.get(key).asString();
    }

    /**
     * [7] 클래스패스 텍스트 리소스를 UTF-8 로 읽기
     *
     * @throws IllegalStateException 파일 없음 또는 읽기 실패 시 발생
     */
    private static String read(ClassLoader loader, String path) {
        try (InputStream in = loader.getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("설정 파일이 없어요: " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("설정 파일을 읽을 수 없어요: " + path, e);
        }
    }
}
