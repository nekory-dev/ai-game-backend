package dev.abandoned.aigame.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.abandoned.aigame.ui.UiTextService.Bundle;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 문구 저장소: 번들 구분(공개, 관리자, 조건부), 언어 대체, 버전, 시작 때 검증. 단위 테스트라 Docker 가 필요 없다. */
class UiTextServiceTest {

    private static UiTextService fixture() { return new UiTextService("classpath:i18n-fixture"); }

    /** [1] 공개 번들에는 관리자와 조건부 영역의 문구가 들어가지 않는다 */
    @Test
    void publicBundleHidesAdminAndGatedStrings() {
        Bundle b = fixture().publicBundle("ko");
        assertThat(b.strings()).containsOnlyKeys("common.hello", "common.plain");
        assertThat(fixture().adminBundle("ko").strings()).containsOnlyKeys("admin.menu.users");
        assertThat(b.strings().toString()).doesNotContain("알파").doesNotContain("계정");
    }

    /** [2] 조건부 문구는 접두어로만 꺼낼 수 있고 나머지는 나오지 않는다 */
    @Test
    void gatedStringsAreOnlyReturnedByPrefix() {
        var s = fixture();
        assertThat(s.gated("ko", "secret.alpha.")).containsOnlyKeys("secret.alpha.line");
        assertThat(s.gated("ko", "nothing.")).isEmpty();
    }

    /** [3] 지원하지 않는 언어는 기본 언어, 지역 표기(en-US)는 언어로 정리, 없는 키는 기본 언어로 채운다 */
    @Test
    void languagesFallBackToTheDefault() {
        var s = fixture();
        assertThat(s.resolve("fr")).isEqualTo("ko");
        assertThat(s.resolve(null)).isEqualTo("ko");
        assertThat(s.resolve("en-US")).isEqualTo("en");
        Bundle en = s.publicBundle("en");
        assertThat(en.strings()).containsEntry("common.hello", "Hello {name}").containsEntry("common.plain", "그대로");
    }

    /** [4] 버전은 내용이 같으면 같고, 언어가 다르면 다르다 */
    @Test
    void versionFollowsTheContent() {
        var s = fixture();
        assertThat(s.publicBundle("ko").version()).isEqualTo(s.publicBundle("ko").version()).hasSize(12);
        assertThat(s.publicBundle("en").version()).isNotEqualTo(s.publicBundle("ko").version());
    }

    private static void write(Path dir, String lang, String file, String json) throws Exception {
        Files.createDirectories(dir.resolve(lang));
        Files.writeString(dir.resolve(lang).resolve(file), json);
    }

    /** [5] 시작 때 검증: 빈 값, 키 중복, 자리표시자 형식, 키 형식 오류는 기동 거부 */
    @Test
    void invalidFilesAreRefused(@TempDir Path dir) throws Exception {
        String base = "file:" + dir;
        write(dir, "ko", "a.json", "{ \"a.one\": \"\" }");
        assertThatThrownBy(() -> new UiTextService(base)).hasMessageContaining("비어 있습니다");

        write(dir, "ko", "a.json", "{ \"a.one\": \"x\" }");
        write(dir, "ko", "b.json", "{ \"a.one\": \"y\" }");
        assertThatThrownBy(() -> new UiTextService(base)).hasMessageContaining("중복");

        write(dir, "ko", "b.json", "{ \"b.two\": \"안녕 {name\" }");
        assertThatThrownBy(() -> new UiTextService(base)).hasMessageContaining("자리표시자 형식");

        write(dir, "ko", "b.json", "{ \"BadKey\": \"x\" }");
        assertThatThrownBy(() -> new UiTextService(base)).hasMessageContaining("키 형식");
    }

    /** [6] 다른 언어의 자리표시자가 기본 언어와 다르면 기동 거부, 기본 언어 파일이 없어도 거부 */
    @Test
    void placeholdersMustMatchAcrossLanguages(@TempDir Path dir) throws Exception {
        String base = "file:" + dir;
        write(dir, "ko", "a.json", "{ \"a.hi\": \"안녕 {name}\" }");
        write(dir, "en", "a.json", "{ \"a.hi\": \"Hi {who}\" }");
        assertThatThrownBy(() -> new UiTextService(base)).hasMessageContaining("자리표시자가 기본 언어와 다릅니다");

        Path noDefault = dir.resolve("only-en");
        write(noDefault, "en", "a.json", "{ \"a.hi\": \"Hi\" }");
        assertThatThrownBy(() -> new UiTextService("file:" + noDefault)).hasMessageContaining("기본 언어");
    }

    /** [7] 실제 문구 파일(resources/i18n)이 검증을 통과하고, 조건부 영역은 공개 번들에 없다 */
    @Test
    void theShippedFilesAreValid() {
        var s = new UiTextService();
        Bundle b = s.publicBundle("ko");
        assertThat(b.strings()).isNotEmpty().containsKey("auth.submit.login");
        assertThat(b.strings()).doesNotContainKeys("title.rowan.footer", "title.noa.footer");
        assertThat(s.gated("ko", "title.rowan.")).isNotEmpty();
    }
}
