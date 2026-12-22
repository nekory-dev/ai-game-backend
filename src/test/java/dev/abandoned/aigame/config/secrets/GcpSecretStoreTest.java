package dev.abandoned.aigame.config.secrets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** GcpSecretStore 의 자격 증명 파일 처리 검증 (클라이언트 생성만으로는 접속하지 않으므로 네트워크 불필요). */
class GcpSecretStoreTest {

    @TempDir Path dir;

    /**
     * [1] 임시 폴더에 가짜 서비스 계정 키 JSON(RSA 2048 개인키) 생성
     *
     * @return 생성된 key.json 경로
     */
    private Path fakeServiceAccountKey() throws Exception {
        var gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        String pem = "-----BEGIN " + "PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(gen.generateKeyPair().getPrivate().getEncoded())
                + "\n-----END " + "PRIVATE KEY-----\n";
        String json = """
                {"type":"service_account","project_id":"p","private_key_id":"k","private_key":%s,
                 "client_email":"sa@p.iam.gserviceaccount.com","client_id":"1","token_uri":"https://oauth2.googleapis.com/token"}"""
                .formatted(tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(pem));
        Path f = dir.resolve("key.json");
        Files.writeString(f, json);
        return f;
    }

    /** [2] 빈 값, 공백, 빈 따옴표는 ADC(기본 자격 증명) 사용을 뜻하는 null */
    @Test
    void blankMeansApplicationDefaultCredentials() {
        assertThat(GcpSecretStore.resolveCredentialsFile(null)).isNull();
        assertThat(GcpSecretStore.resolveCredentialsFile("  ")).isNull();
        assertThat(GcpSecretStore.resolveCredentialsFile("\"\"")).isNull();
    }

    /** [3] .env 의 따옴표 제거, 상대 경로는 작업 디렉터리 기준으로 해석 */
    @Test
    void quotesFromDotEnvFilesAreIgnoredAndRelativePathsResolveAgainstTheWorkingDirectory() throws Exception {
        Path key = fakeServiceAccountKey();
        assertThat(GcpSecretStore.resolveCredentialsFile("\"" + key + "\"")).isEqualTo(key);
        assertThat(GcpSecretStore.resolveCredentialsFile("'" + key + "'")).isEqualTo(key);
        Path relative = Path.of("").toAbsolutePath().relativize(key);
        assertThat(GcpSecretStore.resolveCredentialsFile("./" + relative)).isEqualTo(key.normalize());
    }

    /** [4] 키 파일이 없으면 파일명과 working directory 를 알리는 예외 */
    @Test
    void aMissingFileGivesAHelpfulError() {
        assertThatThrownBy(() -> GcpSecretStore.resolveCredentialsFile("./does-not-exist.json"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does-not-exist.json")
                .hasMessageContaining("working directory");
    }

    /** [5] 서비스 계정 키 파일로 클라이언트 생성 성공 */
    @Test
    void buildsAClientFromAServiceAccountKeyFile() throws Exception {
        try (var store = new GcpSecretStore("my-project", "latest", "\"" + fakeServiceAccountKey() + "\"")) {
            assertThat(store).isNotNull();
        }
    }

    /** [6] 읽을 수 없는 키 파일의 예외 메시지에 파일 내용(비밀값) 비노출 */
    @Test
    void anUnreadableKeyFileDoesNotLeakItsContents() throws Exception {
        Path bad = dir.resolve("bad.json");
        Files.writeString(bad, "{\"private_key\":\"SUPER-SECRET-VALUE\"");
        assertThatThrownBy(() -> new GcpSecretStore("p", "latest", bad.toString()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("SUPER-SECRET-VALUE");
    }
}
