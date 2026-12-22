package dev.abandoned.aigame.config.dotenv;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.env.MockEnvironment;

/** .env 파일 파서와 환경 반영 규칙 검증: 따옴표, 주석, export, 실제 환경변수 우선순위. */
class DotenvEnvironmentPostProcessorTest {

    @TempDir Path dir;

    /** [1] 일반, 따옴표, 주석, export, 공백 줄 파싱 (= 없는 줄은 무시) */
    @Test
    void parsesPlainQuotedCommentedAndExportedLines() {
        var v = DotenvEnvironmentPostProcessor.parse("""
                # a comment
                PLAIN=value
                DOUBLE="double quoted"
                SINGLE='single quoted'
                export EXPORTED=yes
                SPACED = padded value  \s
                WITH_COMMENT=abc # trailing comment
                HASH_IN_QUOTES="a # b"
                EMPTY=
                URL=jdbc:mysql://h:3306/db?a=b&c=d
                NO_EQUALS_LINE
                """);
        assertThat(v).containsEntry("PLAIN", "value").containsEntry("DOUBLE", "double quoted").containsEntry("SINGLE", "single quoted")
                .containsEntry("EXPORTED", "yes").containsEntry("SPACED", "padded value").containsEntry("WITH_COMMENT", "abc")
                .containsEntry("HASH_IN_QUOTES", "a # b").containsEntry("EMPTY", "").containsEntry("URL", "jdbc:mysql://h:3306/db?a=b&c=d")
                .doesNotContainKey("NO_EQUALS_LINE");
    }

    /** [2] 오타로 한쪽에만 붙은 따옴표는 값에 포함하지 않음 */
    @Test
    void aStrayQuoteFromATypoIsNotPartOfTheValue() {
        var v = DotenvEnvironmentPostProcessor.parse("KEY=\"./gcp-key.json\nOTHER=./x.json\"\n");
        assertThat(v).containsEntry("KEY", "./gcp-key.json").containsEntry("OTHER", "./x.json");
    }

    /** [3] CRLF 줄바꿈과 마지막 줄 개행 누락 처리 */
    @Test
    void handlesWindowsLineEndingsAndAMissingFinalNewline() {
        var v = DotenvEnvironmentPostProcessor.parse("A=1\r\nB=\"2\"");
        assertThat(v).containsEntry("A", "1").containsEntry("B", "2");
    }

    /** [4] 실제 환경변수가 .env 파일 값보다 우선 */
    @Test
    void realEnvironmentVariablesWinOverTheFile() throws Exception {
        Path file = dir.resolve(".env");
        Files.writeString(file, "FROM_FILE=file\nSHARED=file\n");
        var env = new StandardEnvironment();
        env.getPropertySources().replace("systemEnvironment", new MapPropertySource("systemEnvironment", java.util.Map.of("SHARED", "real")));
        env.getPropertySources().addFirst(new MapPropertySource("t", java.util.Map.of("DOTENV_FILE", file.toString())));
        new DotenvEnvironmentPostProcessor().postProcessEnvironment(env, null);
        assertThat(env.getProperty("FROM_FILE")).isEqualTo("file");
        assertThat(env.getProperty("SHARED")).isEqualTo("real");
    }

    /** [5] 파일이 없으면 오류 없이 프로퍼티 소스 미등록 */
    @Test
    void aMissingFileIsFine() {
        var env = new MockEnvironment().withProperty("DOTENV_FILE", dir.resolve("nope.env").toString());
        new DotenvEnvironmentPostProcessor().postProcessEnvironment(env, null);
        assertThat(env.getPropertySources().contains(DotenvEnvironmentPostProcessor.SOURCE_NAME)).isFalse();
    }
}
