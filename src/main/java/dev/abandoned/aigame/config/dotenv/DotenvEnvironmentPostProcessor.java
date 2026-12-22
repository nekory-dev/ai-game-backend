package dev.abandoned.aigame.config.dotenv;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * 로컬 {@code .env} 파일 로드 (작업 디렉터리, 또는 {@code DOTENV_FILE} 이 가리키는 파일).
 * 형식: {@code KEY=value} 줄, {@code #} 주석, 선택적 {@code export}, 값을 감싸는 작은따옴표/큰따옴표.
 * 실제 환경 변수, 시스템 프로퍼티, 커맨드라인 인자보다 낮은 우선순위로 등록하므로 배포 환경 값이 항상 우선.
 * 값은 로그에 남기지 않음 (변수 이름만 기록).
 */
public class DotenvEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    static final String SOURCE_NAME = "dotenv";
    private static final Log log = LogFactory.getLog(DotenvEnvironmentPostProcessor.class);

    /** 설정 파일 로드 이후, 시크릿 후처리기가 프로젝트 id / 인증 파일 경로를 읽기 전에 실행. */
    @Override
    public int getOrder() { return Ordered.LOWEST_PRECEDENCE - 100; }

    /**
     * [1] .env 파일을 프로퍼티 소스로 등록
     *
     * 파일이 없으면 건너뜀. 읽기 실패는 경고만 남기고 기동 계속.
     */
    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String configured = environment.getProperty("DOTENV_FILE");
        Path file = Path.of(configured == null || configured.isBlank() ? ".env" : configured);
        if (!Files.isRegularFile(file)) return;
        try {
            Map<String, Object> values = parse(Files.readString(file, StandardCharsets.UTF_8));
            // systemEnvironment 바로 뒤에 두어 실제 환경 변수, 시스템 프로퍼티, 커맨드라인이 우선하도록 함
            if (environment.getPropertySources().contains("systemEnvironment")) {
                environment.getPropertySources().addAfter("systemEnvironment", new MapPropertySource(SOURCE_NAME, values));
            } else {
                environment.getPropertySources().addLast(new MapPropertySource(SOURCE_NAME, values));
            }
            log.info("Loaded " + values.size() + " variable(s) from " + file.toAbsolutePath().normalize() + " (names only: " + values.keySet() + ")");
        } catch (IOException e) {
            log.warn("Could not read " + file.toAbsolutePath().normalize() + ": " + e.getMessage());
        }
    }

    /**
     * [2] dotenv 본문 파싱
     *
     * 빈 줄, # 주석, "=" 없는 줄은 건너뜀. 선언 순서 유지.
     *
     * @param content .env 파일 전체 문자열
     * @return 변수명 대 값 맵
     */
    static Map<String, Object> parse(String content) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String rawLine : content.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            String line = rawLine.strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            if (line.startsWith("export ")) line = line.substring(7).stripLeading();
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String key = line.substring(0, eq).strip();
            out.put(key, unquote(line.substring(eq + 1).strip()));
        }
        return out;
    }

    /**
     * [3] 값 양끝 따옴표 및 인라인 주석 제거
     *
     * 짝이 맞는 따옴표는 벗김. 한쪽에만 남은 따옴표 (오타 예: {@code "./key.json}) 도 값에 넣지 않고 버림.
     * 따옴표 없는 값은 뒤따르는 {@code  # 주석} 을 잘라냄.
     */
    static String unquote(String value) {
        if (value.isEmpty()) return value;
        char first = value.charAt(0);
        if (first == '"' || first == '\'') {
            int close = value.lastIndexOf(first);
            return close > 0 ? value.substring(1, close) : value.substring(1);
        }
        char last = value.charAt(value.length() - 1);
        if (last == '"' || last == '\'') value = value.substring(0, value.length() - 1);
        int hash = value.indexOf(" #");
        return (hash >= 0 ? value.substring(0, hash) : value).strip();
    }
}
