package dev.abandoned.aigame.view;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 모델 응답 본문 끝에 서버가 붙이는 상태 블록(CHARACTER REGISTRY, RELATIONSHIP UPDATE, NEURAL LINK STATUS)을
 * 화면용 구조화 데이터로 분리한다. 블록의 문구 형식은 StatusAssemblyService 이 만들고 이 클래스가 되읽는다.
 * 저장된 본문과 프롬프트 기록은 바꾸지 않고 클라이언트 뷰에서만 분리한다.
 */
public final class StatusBlockParser {

    private StatusBlockParser() {
    }

    /** 분리 결과: narrative 는 블록 앞의 본문, block 은 구조화된 블록 (분리할 수 없으면 null) */
    public record Result(String narrative, ObjectNode block) {
    }

    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    private static final Pattern REGISTRY_HEADER = Pattern.compile("(?m)^\\[\\s*(?:👤|⚠️|📊)?\\s*CHARACTER REGISTRY\\s*\\]\\s*$");
    private static final Pattern REL_HEADER = Pattern.compile("^\\[\\s*(?:👤|⚠️|📊)?\\s*RELATIONSHIP UPDATE\\s*\\]\\s*$");
    private static final Pattern NEURAL_HEADER = Pattern.compile("^\\[\\s*(?:👤|⚠️|📊)?\\s*NEURAL LINK STATUS\\s*\\]\\s*$");
    private static final Pattern REL_LINE = Pattern.compile("^- (.*) / (-?\\d+(?:\\.\\d+)?)%(?: \\(변화: (-?\\d+(?:\\.\\d+)?)% -> (-?\\d+(?:\\.\\d+)?)%\\))?$");
    private static final Pattern STATE_LINE = Pattern.compile("^현재 상태: \\((.*) / (.*)% / (.*)%\\)$");
    private static final Pattern CYBERWARE_LINE = Pattern.compile("^장착 사이버웨어: \\((.*)\\)$");
    private static final Pattern INJURIES_LINE = Pattern.compile("^부상 및 복장: \\((.*)\\)$");
    private static final Pattern THREAT_LINE = Pattern.compile("^주변 분위기/위협: \\((.*)\\)$");
    private static final Pattern SURVIVAL_LINE = Pattern.compile("^전술 분석: \\((.*)%\\)$");
    private static final Pattern ROWAN = Pattern.compile("Rowan|Rowan|" + dev.abandoned.aigame.game.CharacterNames.JA_ROWAN, Pattern.CASE_INSENSITIVE);
    private static final Pattern PAREN = Pattern.compile("\\([^)]+\\)");

    /**
     * [0] 본문 속 상태 블록 줄의 라벨을 다른 언어로 바꾼다 (다운로드용 로그에 한국어 라벨이 남지 않게)
     *
     * 저장된 본문은 한국어 라벨로 고정된 내부 형식이라, 한국어가 아닌 게임의 내보내기에서만 호출한다.
     * 값은 그대로 두고 라벨만 문구 번들(chat.block.*)의 해당 언어 문구로 바꾼다.
     *
     * @param text 키로 문구를 조회하는 함수 (자리표시자 {이름} 포함 원문 반환)
     */
    public static String localizeLabels(String content, java.util.function.Function<String, String> text) {
        if (content == null) return null;
        String[] lines = content.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            Matcher m;
            if (line.equals("- 변화 없음")) { lines[i] = "- " + text.apply("chat.block.noChange"); continue; }
            if ((m = STATE_LINE.matcher(line)).matches()) { lines[i] = text.apply("chat.block.state").replace("{tier}", m.group(1)).replace("{vitality}", m.group(2)).replace("{stability}", m.group(3)); continue; }
            if ((m = CYBERWARE_LINE.matcher(line)).matches()) { lines[i] = text.apply("chat.k004") + " (" + m.group(1) + ")"; continue; }
            if ((m = INJURIES_LINE.matcher(line)).matches()) { lines[i] = text.apply("chat.block.injuries").replace("{value}", m.group(1)); continue; }
            if ((m = THREAT_LINE.matcher(line)).matches()) { lines[i] = text.apply("chat.block.threat").replace("{value}", m.group(1)); continue; }
            if ((m = SURVIVAL_LINE.matcher(line)).matches()) { lines[i] = text.apply("chat.block.survival").replace("{value}", m.group(1)); continue; }
            if ((m = REL_LINE.matcher(line)).matches() && m.group(3) != null) {
                String change = text.apply("chat.block.change").replace("{from}", m.group(3)).replace("{to}", m.group(4));
                lines[i] = "- " + m.group(1) + " / " + m.group(2) + "%" + change;
            }
        }
        return String.join("\n", lines);
    }

    /**
     * [1] 본문에서 상태 블록 분리
     *
     * 해석하지 못하는 줄은 블록 전체를 포기하지 않고 unparsed 목록에 그대로 담는다 (화면은 구조화된 부분만 꾸미고 나머지는 평문으로 표시).
     * 블록 머리말(CHARACTER REGISTRY)이 없으면 본문 전체를 그대로 돌려준다.
     *
     * @param content 저장된 모델 응답 본문 (마스킹 이전의 실제 값)
     * @param deadNames 사망 처리된 인물 이름 목록 (스캔 목록에서 제외할 대상)
     */
    public static Result split(String content, Set<String> deadNames) {
        if (content == null) return new Result("", null);
        Matcher h = REGISTRY_HEADER.matcher(content);
        if (!h.find()) return new Result(content, null);
        String narrative = content.substring(0, h.start()).stripTrailing();
        String[] lines = content.substring(h.end()).split("\n", -1);

        ArrayNode registry = F.arrayNode();
        ArrayNode relationships = F.arrayNode();
        ObjectNode neural = F.objectNode();
        ArrayNode unparsed = F.arrayNode();
        String section = "REGISTRY";
        boolean sawRelationships = false, sawNeural = false;   // 본문에 없는 구역은 빈 값이 아니라 아예 내려보내지 않는다 (첫 안내 메시지 등)
        for (String raw : lines) {
            String line = raw.stripTrailing();
            if (line.isBlank()) continue;
            if (REL_HEADER.matcher(line).matches()) { section = "REL"; sawRelationships = true; continue; }
            if (NEURAL_HEADER.matcher(line).matches()) { section = "NEURAL"; sawNeural = true; continue; }
            boolean ok = switch (section) {
                case "REGISTRY" -> addRegistry(registry, line, deadNames);
                case "REL" -> addRelationship(relationships, line);
                default -> addNeural(neural, line);
            };
            if (!ok) unparsed.add(line);
        }
        ObjectNode block = F.objectNode();
        block.set("registry", registry);
        if (sawRelationships) block.set("relationships", relationships);
        if (sawNeural) block.set("neuralLink", neural);
        if (!unparsed.isEmpty()) block.set("unparsed", unparsed);
        return new Result(narrative, block);
    }

    /** [2] 등록부 한 줄 해석 (이름 / 나이 / 성별 / 티어 / 특기). 사망자는 목록에서 제외하고 true 반환 */
    private static boolean addRegistry(ArrayNode out, String line, Set<String> deadNames) {
        if (!line.startsWith("- ")) return false;
        // 특기(마지막 칸)에 " / " 가 들어 있을 수 있으므로 앞 4칸만 나누고 나머지는 특기로 둔다
        String[] f = line.substring(2).split(" / ", 5);
        if (f.length != 5) return false;
        String name = f[0].trim();
        for (String dead : deadNames) {
            if (!dead.isEmpty() && (name.contains(dead) || dead.contains(name))) return true;
        }
        out.addObject().put("name", f[0]).put("age", f[1]).put("gender", f[2]).put("tier", f[3]).put("specialty", f[4]);
        return true;
    }

    /** [3] 관계 변화 한 줄 해석. "변화 없음" 줄은 빈 목록으로 처리 */
    private static boolean addRelationship(ArrayNode out, String line) {
        if (line.equals("- 변화 없음")) return true;
        Matcher m = REL_LINE.matcher(line);
        if (!m.matches()) return false;
        ObjectNode n = out.addObject();
        n.put("name", m.group(1));
        double affinity = Double.parseDouble(m.group(2));
        putNum(n, "affinity", affinity);
        if (m.group(3) != null) {
            putNum(n, "from", Double.parseDouble(m.group(3)));
            putNum(n, "to", Double.parseDouble(m.group(4)));
        }
        n.put("rowanSecret", ROWAN.matcher(m.group(1)).find() && affinity == 299);
        return true;
    }

    /** [4] 신경 링크 상태 줄 해석 */
    private static boolean addNeural(ObjectNode out, String line) {
        Matcher m;
        if ((m = STATE_LINE.matcher(line)).matches()) {
            out.put("tier", m.group(1)).put("vitality", m.group(2)).put("neuralStability", m.group(3));
        } else if ((m = CYBERWARE_LINE.matcher(line)).matches()) {
            out.put("cyberware", m.group(1));
        } else if ((m = INJURIES_LINE.matcher(line)).matches()) {
            out.put("injuries", m.group(1));
        } else if ((m = THREAT_LINE.matcher(line)).matches()) {
            out.put("threat", m.group(1));
        } else if ((m = SURVIVAL_LINE.matcher(line)).matches()) {
            out.put("survival", m.group(1));
        } else {
            return false;
        }
        return true;
    }

    /** [5] 정수로 떨어지는 값은 정수로 표기 */
    private static void putNum(ObjectNode n, String key, double v) {
        if (v == Math.rint(v)) n.put(key, (long) v); else n.put(key, v);
    }

    /** [6] 사망 인물의 비교용 이름 목록 생성 (괄호 표기 제거) */
    public static Set<String> deadNamesOf(Iterable<tools.jackson.databind.JsonNode> npcs) {
        List<String> names = new ArrayList<>();
        for (tools.jackson.databind.JsonNode n : npcs) {
            if (StatusText.isDead(n.path("status").asString(""))) {
                String name = PAREN.matcher(n.path("name").asString("")).replaceAll("").trim();
                if (!name.isEmpty()) names.add(name);
            }
        }
        return new java.util.LinkedHashSet<>(names);
    }
}
