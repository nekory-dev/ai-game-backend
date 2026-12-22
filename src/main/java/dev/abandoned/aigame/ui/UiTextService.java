package dev.abandoned.aigame.ui;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 화면 글자 저장소. 화면(프런트엔드)은 글자를 가지지 않고 서버가 키 기준으로 내려준 문구만 표시한다.
 * 문구 파일은 resources/i18n/{언어}/{영역}.json (키: 값, 값의 {이름} 은 자리표시자).
 * 영역 이름이 admin 인 파일은 관리자 번들, gated- 로 시작하는 파일은 조건을 만족한 사용자에게만 별도 API 로 내려가고 공개 번들에는 들어가지 않는다.
 *
 * <p>시작할 때 문구 파일을 모두 읽어 검증하고 메모리에 보관한다. 키가 파일 사이에서 겹치거나, 값이 비었거나, 자리표시자 형식이 틀리면 기동을 거부한다.
 * 기본 언어가 아닌 언어는 없는 키를 기본 언어 문구로 채우고 경고를 남긴다.
 */
@Service
public class UiTextService {

    /** 한 언어의 문구 묶음. version 은 내용 해시이며 변경 감지(ETag)에 쓴다. */
    public record Bundle(String lang, String version, Map<String, String> strings) {}

    private static final Logger log = LoggerFactory.getLogger(UiTextService.class);

    static final String DEFAULT_LANG = "ko";
    static final String ADMIN_DOMAIN = "admin";
    static final String GATED_PREFIX = "gated-";
    private static final Pattern KEY = Pattern.compile("^[a-z][a-zA-Z0-9]*(\\.[a-zA-Z0-9_]+)+$");
    private static final Pattern BRACES = Pattern.compile("[{}]");
    // 서버 치환 토큰({{PLAYER_NAME}})은 화면에서 그대로 해석하는 값이므로 자리표시자 검사에서 제외
    private static final Pattern TOKEN = Pattern.compile("\\{\\{[A-Z][A-Z0-9_]*\\}\\}");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[a-zA-Z][a-zA-Z0-9]*\\}");

    /** 영역(파일 이름) 별 문구: 언어 -> 영역 -> (키 -> 값) */
    private final Map<String, Map<String, Map<String, String>>> byLang = new TreeMap<>();

    /** 이용자에게 여는 언어 (쉼표 구분, 예: ko,en). 비어 있거나 설정이 없으면 문구 파일이 있는 언어 전부. 기본 언어는 항상 포함. */
    @org.springframework.beans.factory.annotation.Value("${app.languages.enabled:ko}")
    private String enabledProperty;

    public UiTextService() {
        this("classpath:i18n");
    }

    /** 테스트에서 다른 문구 폴더를 읽기 위한 생성자. */
    UiTextService(String base) {
        load(base);
        validate();
    }

    /** [1] 지원하는 언어 (문구 파일이 있고 설정으로 열린 언어) */
    public Set<String> languages() {
        if (enabledProperty == null || enabledProperty.isBlank()) return Collections.unmodifiableSet(byLang.keySet());
        Set<String> out = new TreeSet<>();
        for (String code : enabledProperty.split(",")) {
            String c = code.trim().toLowerCase();
            if (byLang.containsKey(c)) out.add(c);
        }
        out.add(DEFAULT_LANG);
        return Collections.unmodifiableSet(out);
    }

    /** [1-1] 지원 언어 자신의 이름 (common.language_name, 없으면 코드). 선택 버튼에 그 언어의 글자로 표시한다. */
    public String languageName(String code) {
        String name = publicBundle(code).strings().get("common.language_name");
        return name != null ? name : code;
    }

    /** [2] 기본 언어 */
    public String defaultLang() {
        return DEFAULT_LANG;
    }

    /** [3] 요청 언어를 지원 언어로 정리 (지원하지 않으면 기본 언어) */
    public String resolve(String requested) {
        if (requested == null) return DEFAULT_LANG;
        String lang = requested.trim().toLowerCase();
        int dash = lang.indexOf('-');
        if (dash > 0) lang = lang.substring(0, dash);
        return languages().contains(lang) ? lang : DEFAULT_LANG;
    }

    /**
     * [3-1] 키 하나의 문구 조회 (공개와 조건부 영역 모두, 관리자 영역 제외). 서버가 직접 쓰는 문구용이며 클라이언트로 내려가지 않는다.
     *
     * @param lang 언어 코드 (지원하지 않으면 기본 언어, 없는 키는 기본 언어 문구로 대체)
     * @return 문구, 키가 없으면 null
     */
    public String text(String lang, String key) {
        return merged(resolve(lang), domain -> !domain.equals(ADMIN_DOMAIN)).get(key);
    }

    /** [4] 공개 번들 (로그인 전 화면 포함, admin 과 gated- 영역 제외) */
    public Bundle publicBundle(String lang) {
        return bundle(lang, domain -> !domain.equals(ADMIN_DOMAIN) && !domain.startsWith(GATED_PREFIX));
    }

    /** [5] 관리자 번들 (admin 영역만, 관리자 API 로만 내려준다) */
    public Bundle adminBundle(String lang) {
        return bundle(lang, domain -> domain.equals(ADMIN_DOMAIN));
    }

    /** [6] 조건부 문구: gated- 영역에서 키가 prefix 로 시작하는 것만 (호출하는 쪽이 조건을 확인한 뒤 사용) */
    public Map<String, String> gated(String lang, String prefix) {
        Map<String, String> out = new LinkedHashMap<>();
        merged(resolve(lang), d -> d.startsWith(GATED_PREFIX)).forEach((k, v) -> { if (k.startsWith(prefix)) out.put(k, v); });
        return out;
    }

    /** [7] 조건에 맞는 영역의 문구를 합쳐 번들 생성 (버전은 키 순서대로 이어 붙인 내용의 해시) */
    private Bundle bundle(String lang, java.util.function.Predicate<String> domains) {
        String resolved = resolve(lang);
        Map<String, String> strings = new TreeMap<>(merged(resolved, domains));
        return new Bundle(resolved, version(strings), Collections.unmodifiableMap(strings));
    }

    /** [8] 기본 언어 문구 위에 해당 언어 문구를 덮어쓴 결과 */
    private Map<String, String> merged(String lang, java.util.function.Predicate<String> domains) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String code : lang.equals(DEFAULT_LANG) ? new String[] {DEFAULT_LANG} : new String[] {DEFAULT_LANG, lang}) {
            Map<String, Map<String, String>> domainsOfLang = byLang.getOrDefault(code, Map.of());
            domainsOfLang.forEach((domain, strings) -> { if (domains.test(domain)) out.putAll(strings); });
        }
        return out;
    }

    private static String version(Map<String, String> strings) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            strings.forEach((k, v) -> md.update((k + "\u0000" + v + "\u0001").getBytes(StandardCharsets.UTF_8)));
            return HexFormat.of().formatHex(md.digest()).substring(0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void load(String base) {
        var resolver = new PathMatchingResourcePatternResolver();
        var mapper = JsonMapper.builder().build();
        try {
            for (Resource r : resolver.getResources(base + "/*/*.json")) {
                String path = r.getURL().getPath();
                String file = path.substring(path.lastIndexOf('/') + 1);
                String lang = path.substring(0, path.lastIndexOf('/'));
                lang = lang.substring(lang.lastIndexOf('/') + 1);
                String domain = file.substring(0, file.length() - ".json".length());
                try (InputStream in = r.getInputStream()) {
                    Map<String, String> strings = mapper.readValue(in, new TypeReference<LinkedHashMap<String, String>>() {});
                    byLang.computeIfAbsent(lang, k -> new TreeMap<>()).put(domain, strings);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("문구 파일을 읽지 못했습니다.", e);
        }
        if (!byLang.containsKey(DEFAULT_LANG)) throw new IllegalStateException("기본 언어(" + DEFAULT_LANG + ") 문구 파일이 없습니다.");
    }

    /** [9] 키 형식, 빈 값, 자리표시자 형식, 영역 사이 키 중복, 다른 언어의 키 누락과 자리표시자 불일치 검사 */
    private void validate() {
        Map<String, String> defaults = new LinkedHashMap<>();
        // 기본 언어를 먼저 검사해야 다른 언어를 그 기준과 비교할 수 있다
        var ordered = new java.util.ArrayList<>(byLang.entrySet());
        ordered.sort(java.util.Comparator.comparing(e -> !e.getKey().equals(DEFAULT_LANG)));
        for (var lang : ordered) {
            Map<String, String> seen = new LinkedHashMap<>();
            for (var domain : lang.getValue().entrySet()) {
                for (var e : domain.getValue().entrySet()) {
                    String where = lang.getKey() + "/" + domain.getKey() + ": " + e.getKey();
                    if (!KEY.matcher(e.getKey()).matches()) throw new IllegalStateException("문구 키 형식이 올바르지 않습니다 (" + where + ")");
                    if (e.getValue() == null || e.getValue().isBlank()) throw new IllegalStateException("문구 값이 비어 있습니다 (" + where + ")");
                    String stripped = PLACEHOLDER.matcher(TOKEN.matcher(e.getValue()).replaceAll("")).replaceAll("");
                    if (BRACES.matcher(stripped).find()) throw new IllegalStateException("자리표시자 형식이 올바르지 않습니다 (" + where + ")");
                    if (seen.put(e.getKey(), domain.getKey()) != null) throw new IllegalStateException("문구 키가 중복됩니다 (" + where + ")");
                }
            }
            if (lang.getKey().equals(DEFAULT_LANG)) {
                seen.forEach((k, d) -> defaults.put(k, valueOf(DEFAULT_LANG, k)));
            } else {
                for (String key : defaults.keySet()) {
                    if (!seen.containsKey(key)) { log.warn("{} 문구가 없어 기본 언어로 대신합니다: {}", lang.getKey(), key); continue; }
                    if (!placeholders(defaults.get(key)).equals(placeholders(valueOf(lang.getKey(), key)))) {
                        throw new IllegalStateException("자리표시자가 기본 언어와 다릅니다 (" + lang.getKey() + ": " + key + ")");
                    }
                }
            }
        }
    }

    private String valueOf(String lang, String key) {
        for (Map<String, String> strings : byLang.get(lang).values()) if (strings.containsKey(key)) return strings.get(key);
        return null;
    }

    private static Set<String> placeholders(String text) {
        var found = new java.util.TreeSet<String>();
        var m = PLACEHOLDER.matcher(TOKEN.matcher(text).replaceAll(""));
        while (m.find()) found.add(m.group());
        return found;
    }
}
