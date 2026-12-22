package dev.abandoned.aigame.game.session.logic;

import dev.abandoned.aigame.game.CharacterNames;
import dev.abandoned.aigame.game.GameData;
import dev.abandoned.aigame.game.PromptLanguage;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.regex.Pattern;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** 새 게임 시작 로직 (초기 관계, 초기 상태). TS game hook ts, constants.ts 이식. */
public final class InitialStateFactory {
    private InitialStateFactory() {}

    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    private static final List<String> FAMILY = List.of("rowan", "jules", "alex", "wren");

    private static final List<String> POSITIVE = List.of("친구", "동료", "아군", "신뢰", "연인", "호감", "좋아함", "동경", "은인", "파트너", "소중한",
            "가족", "조력자", "스승", "제자", "사랑", "호의", "추종", "심복", "주인", "충성");
    private static final List<String> NEGATIVE = List.of("적", "원수", "증오", "싫어함", "경쟁", "라이벌", "경계", "대립", "혐오", "쓰레기", "배신자",
            "타깃", "원한", "악연", "불신", "혐오", "죽이려 함", "숙적", "피로 씻어야 할");

    /**
     * [1] 이름 정규화 (마크다운 기호, 괄호 이후, 선행 기호, 공백 제거)
     *
     * JS: name.replace(/[*_]/g,'').split('(')[0].replace(/^[-*•\s]+/,'').replace(/\s/g,'').trim() 와 동일 결과 유지.
     */
    static String normalizeName(String name) {
        String s = name.replaceAll("[*_]", "");
        int paren = s.indexOf('(');
        if (paren >= 0) s = s.substring(0, paren);
        return s.replaceAll("^[-*•\\s]+", "").replaceAll("\\s", "").strip();
    }

    /**
     * [2] 프리셋 캐릭터 프로필 여부 판정 (이름과 배경이 모두 일치)
     */
    public static boolean isPresetProfile(GameData data, JsonNode profile) {
        for (JsonNode p : data.presetCharacters()) {
            if (p.path("name").asString("").equals(profile.path("name").asString(""))
                    && p.path("background").asString("").equals(profile.path("background").asString(""))) return true;
        }
        return false;
    }

    /**
     * [3] 프리셋 캐릭터 이름 여부 판정 (배경 문구 무관)
     */
    public static boolean isPresetName(GameData data, String name) {
        for (JsonNode p : data.presetCharacters()) if (p.path("name").asString("").equals(name)) return true;
        return false;
    }

    /**
     * [4] 초기 관계 목록 생성 (캐릭터 ID당 1건)
     *
     * TS getInitialRelationships(profile) 이식. 원본은 추가 NPC 를 두 번 나열했으므로 ID 중복은 건너뛴다.
     * Noa 0, Rowan 100, Noa로 플레이 시 Alex 100 / 카일라 -100 / 엘리제 -200, 가족끼리는 400, 그 외 0. 본인은 제외.
     */
    public static ArrayNode relationships(GameData data, JsonNode profile) {
        String player = profile.path("name").asString("").strip();
        ArrayNode coreData = CoreDataFactory.generate(data, profile);
        String playerId = java.util.Objects.requireNonNullElse(CharacterNames.idOf(player, data.language()), "");
        boolean playerIsFamily = FAMILY.contains(playerId);

        Map<String, ObjectNode> byId = new LinkedHashMap<>();
        for (JsonNode c : coreData) {
            String id = c.path("id").asString("");
            if (byId.containsKey(id)) continue;
            String targetName = c.path("name").asString("").split(" ")[0];
            int affinity;
            if (id.equals("noa")) affinity = 0;
            else if (id.equals("rowan")) affinity = 100;
            else if (CharacterNames.is(player, "noa", data.language())) {
                affinity = switch (id) { case "alex" -> 100; case "jules" -> -100; case "wren" -> -200; default -> 0; };
            } else if (playerIsFamily && FAMILY.contains(id)) affinity = 400;
            else affinity = 0;
            if (targetName.equals(player)) continue;
            ObjectNode rel = F.objectNode();
            rel.put("targetId", id);
            rel.put("targetName", targetName);
            rel.put("affinity", affinity);
            byId.put(id, rel);
        }
        ArrayNode result = F.arrayNode();
        byId.values().forEach(result::add);
        return result;
    }

    /**
     * [5] 커스텀 캐릭터의 관계 서술문에서 시작 호감도 추정 (키워드 기반)
     *
     * 캐릭터 이름 또는 ID 앞 35자, 뒤 55자 구간에서 부정 키워드를 먼저 검사하고 없으면 긍정 키워드를 검사한다.
     *
     * @param relation 관계 서술문
     * @param base 기본 관계 목록 (원본은 수정하지 않고 복사본 반환)
     */
    public static ArrayNode relationsFromText(GameData data, String relation, ArrayNode base) {
        return relationsFromText(data, relation, base, GameState.DEFAULT_LANGUAGE);
    }

    /** 영어 관계 서술문의 호감도 키워드 (단어 단위, 대소문자 무시) */
    private static final Pattern EN_NEGATIVE = wordPattern("enem(?:y|ies)", "foes?", "hat(?:e|es|ed|red|ing)", "despis\\w*", "loath\\w*", "rivals?", "rivalry", "distrust\\w*", "wary",
            "hostil\\w*", "betray\\w*", "traitors?", "scum", "trash", "grudges?", "resent\\w*", "nemesis", "vendetta", "targets?", "tries to kill", "out to kill");
    private static final Pattern EN_VERY_NEGATIVE = wordPattern("nemesis", "sworn enem(?:y|ies)", "arch-?enem(?:y|ies)", "vendetta", "avenged?", "blood feud");
    private static final Pattern EN_POSITIVE = wordPattern("friends?", "friendly", "friendship", "all(?:y|ies)", "comrades?", "partners?", "trust\\w*", "lovers?", "loved?", "likes?", "fond\\w*",
            "admir\\w*", "adore\\w*", "savior", "benefactor", "precious", "cherish\\w*", "famil(?:y|ial)", "helpers?", "mentors?", "disciples?", "apprentices?", "goodwill", "follower",
            "devot\\w*", "confidant", "master", "loyal\\w*");
    private static final Pattern EN_LOYAL = wordPattern("master", "loyal\\w*", "helpers?", "aide");
    private static final Pattern EN_DEEP = wordPattern("lovers?", "special", "precious", "famil(?:y|ial)", "loved?", "beloved", "soulmate");

    private static Pattern wordPattern(String... words) {
        return Pattern.compile("\\b(?:" + String.join("|", words) + ")\\b", Pattern.CASE_INSENSITIVE);
    }

    /**
     * [5-1] 커스텀 캐릭터의 관계 서술문에서 시작 호감도 추정 (게임 언어의 키워드 사용)
     *
     * 한국어는 기존 키워드, 영어는 단어 단위 영어 키워드이고 인물은 이름, 영문 이름, id 를 대소문자 구분 없이 찾는다.
     * 키워드가 없는 언어는 기존(한국어) 방식으로 처리한다.
     *
     * @param lang 게임 언어 코드
     */
    public static ArrayNode relationsFromText(GameData data, String relation, ArrayNode base, String lang) {
        if ("ja".equals(lang)) return relationsFromJapaneseText(data, relation, base);
        if (!"en".equals(lang)) return relationsFromKoreanText(data, relation, base);
        ArrayNode updated = base.deepCopy();
        for (ObjectNode core : data.coreLoreData()) {
            String coreName = normalizeName(core.path("name").asString(""));
            String coreId = core.path("id").asString("");
            String english = data.englishNameOf(coreId);
            int namePos = -1;
            for (String needle : english == null ? List.of(coreName, coreId) : List.of(coreName, coreId, english)) {
                if (needle.isEmpty()) continue;
                java.util.regex.Matcher m = Pattern.compile(Pattern.quote(needle), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(relation);
                if (m.find()) { namePos = m.start(); break; }
            }
            if (namePos == -1) continue;
            int idx = -1;
            for (int i = 0; i < updated.size(); i++) {
                if (normalizeName(updated.get(i).path("targetName").asString("")).equals(coreName)) { idx = i; break; }
            }
            if (idx == -1) continue;

            int affinity = 0;
            String segment = relation.substring(Math.max(0, namePos - 35), Math.min(relation.length(), namePos + 55));
            if (EN_NEGATIVE.matcher(segment).find()) {
                affinity = EN_VERY_NEGATIVE.matcher(segment).find() ? -800 : -300;
            } else if (EN_POSITIVE.matcher(segment).find()) {
                affinity = 300;
                if (EN_LOYAL.matcher(segment).find()) affinity = 600;
                if (EN_DEEP.matcher(segment).find()) affinity = 800;
            }
            ((ObjectNode) updated.get(idx)).put("affinity", affinity);
        }
        return updated;
    }

    /** [5-3] 일본어 관계 서술문의 호감도 추정 (이름과 id 로 인물을 찾고, 앞 35자 뒤 55자 구간의 키워드를 부분 문자열로 읽음) */
    private static ArrayNode relationsFromJapaneseText(GameData data, String relation, ArrayNode base) {
        ArrayNode updated = base.deepCopy();
        for (ObjectNode core : data.coreLoreData()) {
            String coreName = normalizeName(core.path("name").asString(""));
            String coreId = core.path("id").asString("");
            int namePos = !coreName.isEmpty() && relation.contains(coreName) ? relation.indexOf(coreName) : relation.toLowerCase(java.util.Locale.ROOT).indexOf(coreId);
            if (namePos == -1) continue;
            int idx = -1;
            for (int i = 0; i < updated.size(); i++) {
                if (normalizeName(updated.get(i).path("targetName").asString("")).equals(coreName)) { idx = i; break; }
            }
            if (idx == -1) continue;
            String segment = relation.substring(Math.max(0, namePos - 35), Math.min(relation.length(), namePos + 55));
            ((ObjectNode) updated.get(idx)).put("affinity", RelationKeywordsJa.affinity(segment, true));
        }
        return updated;
    }

    /** [5-2] 한국어 관계 서술문의 호감도 추정 (기존 방식) */
    private static ArrayNode relationsFromKoreanText(GameData data, String relation, ArrayNode base) {
        ArrayNode updated = base.deepCopy();
        for (ObjectNode core : data.coreLoreData()) {
            String coreName = normalizeName(core.path("name").asString(""));
            String coreId = core.path("id").asString("");
            if (!(relation.contains(coreName) || relation.contains(coreId))) continue;
            int idx = -1;
            for (int i = 0; i < updated.size(); i++) {
                if (normalizeName(updated.get(i).path("targetName").asString("")).equals(coreName)) { idx = i; break; }
            }
            if (idx == -1) continue;

            int affinity = 0;
            int namePos = relation.indexOf(coreName) != -1 ? relation.indexOf(coreName) : relation.indexOf(coreId);
            String segment = relation.substring(Math.max(0, namePos - 35), Math.min(relation.length(), namePos + 55));
            boolean negative = NEGATIVE.stream().anyMatch(segment::contains);
            boolean positive = POSITIVE.stream().anyMatch(segment::contains);
            if (negative) {
                affinity = -300;
                if (segment.contains("숙적") || segment.contains("피로 씻어야")) affinity = -800;
            } else if (positive) {
                affinity = 300;
                if (segment.contains("주인") || segment.contains("충성") || segment.contains("조력자")) affinity = 600;
                if (segment.contains("연인") || segment.contains("특별") || segment.contains("소중한") || segment.contains("가족") || segment.contains("사랑")) affinity = 800;
            }
            ((ObjectNode) updated.get(idx)).put("affinity", affinity);
        }
        return updated;
    }

    /**
     * [6] 시작 티어 결정 (profile.initialTier, 없으면 profile.tier 의 숫자, 없거나 0 이면 15)
     */
    public static int startingTier(JsonNode profile) {
        if (profile.has("initialTier") && profile.get("initialTier").isNumber()) return profile.get("initialTier").asInt();
        String digits = leadingInt(profile.path("tier").asString(""));
        if (digits.isEmpty()) return 15;
        int n = Integer.parseInt(digits);
        return n == 0 ? 15 : n;
    }

    /**
     * [7] 선행 정수 문자열 추출 (JS parseInt 와 동일하게 부호 + 선행 숫자만)
     */
    private static String leadingInt(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\s*[-+]?\\d+").matcher(s);
        return m.find() ? m.group().strip().replace("+", "") : "";
    }

    /** {@link #newGame} 결과 (초기 상태, 플레이어 직업). */
    public record NewGame(ObjectNode status, String playerJob) {}

    /**
     * [8] 새 게임 초기 상태(status) 생성
     *
     * 프리셋 캐릭터는 사이버웨어에 C.P. (Cognitive Profiler) 를 보장한다. 직업은 코어 데이터에서 찾고 없으면 "용병".
     *
     * @return 초기 status 와 플레이어 직업
     */
    public static NewGame newGame(GameData data, ObjectNode profile, ArrayNode coreData, ArrayNode relationships) {
        return newGame(data, profile, coreData, relationships, StatusTexts.KO);
    }

    /**
     * [8-0] 초기 상태 문구 묶음 (게임 언어별). 기본 직업, 플레이어 상태와 행동, 부상, 위협, Victor 항목의 값.
     */
    public record StatusTexts(String job, String normal, String idle, String stable, String low, String active, String victorAge, String victorGender, String victorSpecialty) {
        public static final StatusTexts KO = new StatusTexts("용병", "정상", "대기", "안정적", "낮음", "활동 중", "45세", "남성", "반토르 이사 / Rowan의 연인");

        /** [1] 문구 조회 함수로 묶음 생성 (키는 status.* 와 story.*) */
        public static StatusTexts of(java.util.function.Function<String, String> get) {
            return new StatusTexts(get.apply("status.mercenary"), get.apply("status.normal"), get.apply("status.idle"), get.apply("status.stable"), get.apply("status.low"),
                    get.apply("status.active"), get.apply("story.victor_age"), get.apply("story.victor_gender"), get.apply("story.victor_specialty"));
        }
    }

    /**
     * [8-1] 새 게임 초기 상태(status) 생성 (문구를 게임 언어로 지정)
     */
    public static NewGame newGame(GameData data, ObjectNode profile, ArrayNode coreData, ArrayNode relationships, StatusTexts texts) {
        int tier = startingTier(profile);

        String cyberware = profile.path("cyberware").asString("");
        if (isPresetName(data, profile.path("name").asString(""))) {
            if (!cyberware.contains("C.P.") && !cyberware.contains("Cognitive Profiler")) {
                cyberware = cyberware.isEmpty() ? "C.P. (Cognitive Profiler)" : cyberware + ", C.P. (Cognitive Profiler)";
            }
        }

        String name = profile.path("name").asString("");
        String mappedId = CharacterNames.idOf(name, data.language());
        String job = texts.job();
        for (JsonNode c : coreData) {
            String id = c.path("id").asString("");
            String cName = c.path("name").asString("");
            if (id.equals("player") || (mappedId != null && id.equals(mappedId)) || cName.equals(name) || cName.contains(name)) {
                String j = c.path("job").asString("");
                if (!j.isEmpty()) job = j;
                break;
            }
        }

        ObjectNode player = F.objectNode();
        player.put("name", name);
        player.put("age", profile.path("age").asString(""));
        player.put("gender", profile.path("gender").asString(""));
        player.put("tier", Integer.toString(tier));
        player.put("specialty", job);
        player.put("status", texts.normal());
        player.put("action", texts.idle());
        player.put("id", "player");

        ObjectNode status = F.objectNode();
        status.put("tier", tier);
        status.put("vitality", 100);
        status.put("neuralStability", 85);
        status.put("injuries", texts.stable());
        status.put("threatLevel", texts.low());
        status.put("survivalChance", 95);
        status.put("cyberware", cyberware);
        status.set("npcs", F.arrayNode().add(player));
        ArrayNode encountered = F.arrayNode();
        encountered.add(victor(texts, data.language()));
        encountered.add(player.deepCopy());
        status.set("allEncounteredNPCs", encountered);
        status.set("relationships", relationships);
        status.set("narrativeLog", F.arrayNode());
        status.set("compressedMemories", F.arrayNode());
        status.set("npcMemory", F.objectNode());
        status.set("liveCoreData", coreData.deepCopy());
        return new NewGame(status, job);
    }

    private static ObjectNode victor(StatusTexts texts, String lang) {
        ObjectNode n = F.objectNode();
        n.put("id", "rowan_lover");
        n.put("name", CharacterNames.labelOf("victor", lang));
        n.put("age", texts.victorAge());
        n.put("gender", texts.victorGender());
        n.put("tier", "53");
        n.put("specialty", texts.victorSpecialty());
        n.put("status", texts.active());
        n.put("action", texts.idle());
        return n;
    }

    /**
     * [9] 새 게임 첫 모델 메시지(부팅 화면, 캐릭터 등록) 생성
     */
    public static String welcomeText(JsonNode profile, JsonNode status, String job) {
        return welcomeText(profile, status, job, profile.path("name").asString(""), READY_KO);
    }

    /** 새 게임 첫 메시지의 시작 안내 문구 (한국어) */
    public static final String READY_KO = "시스템이 준비되었습니다. 현재 어디서 무엇을 하고 있는지 입력하여 시뮬레이션을 시작하십시오.";

    /**
     * [9-1] 새 게임 첫 모델 메시지 생성 (게임 언어의 시작 안내와 화면 이름 사용)
     *
     * @param shownName 화면에 보일 이름 (식별자 name 대신. 영어 게임은 영문 이름)
     * @param ready 시작 안내 문구 (게임 언어)
     */
    public static String welcomeText(JsonNode profile, JsonNode status, String job, String shownName, String ready) {
        return "[ SYSTEM BOOT SEQUENCE COMPLETE ]\n[ NEURAL LINK ESTABLISHED ]\n\n>>> SUBJECT IDENTITY\nNAME: " + shownName
                + "\nBACKGROUND: \"" + profile.path("background").asString("")
                + "\"\n\n" + ready + "\n\n[ 👤 CHARACTER REGISTRY ]\n- "
                + shownName + " / " + profile.path("age").asString("") + " / " + profile.path("gender").asString("")
                + " / " + status.path("tier").asInt() + " / " + job;
    }
}
