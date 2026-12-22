package dev.abandoned.aigame.userkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.abandoned.aigame.config.AppProperties;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** 이용자 API 키 암호화 검증: 왕복, IV 난수성, 변조와 다른 사용자 거절, 마스터 키 형식. */
class ApiKeyVaultTest {

    /** "0123456789abcdef0123456789abcdef" (32바이트) 의 base64. 시험 전용 값. */
    static final String MASTER = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    static final String KEY = "fakeKeyTEST-user-key_0123456789abcdefghij";

    private static ApiKeyVault vault(String master, int version) {
        AppProperties props = new AppProperties();
        props.getUserKey().setEncryptionKey(master);
        props.getUserKey().setKeyVersion(version);
        return new ApiKeyVault(props);
    }

    /** [1] 암호화한 키를 같은 사용자로 복호화하면 원문과 같다 */
    @Test
    void sealedKeyOpensToTheSameText() {
        var v = vault(MASTER, 1);
        assertThat(v.open(7, v.seal(7, KEY))).isEqualTo(KEY);
    }

    /** [2] 암호문에 평문이 그대로 들어 있지 않고, 같은 키도 저장마다 IV 와 암호문이 다르다 */
    @Test
    void ciphertextHidesThePlaintextAndDiffersEveryTime() {
        var v = vault(MASTER, 1);
        var a = v.seal(7, KEY);
        var b = v.seal(7, KEY);
        assertThat(new String(a.ciphertext(), StandardCharsets.ISO_8859_1)).doesNotContain(KEY).doesNotContain("AIza");
        assertThat(a.iv()).hasSize(12).isNotEqualTo(b.iv());
        assertThat(a.ciphertext()).isNotEqualTo(b.ciphertext());
    }

    /** [3] 다른 사용자 id 로는 복호화되지 않는다 (행을 다른 계정으로 옮겨 붙여도 무효) */
    @Test
    void anotherUserCannotOpenIt() {
        var v = vault(MASTER, 1);
        var sealed = v.seal(7, KEY);
        assertThatThrownBy(() -> v.open(8, sealed)).isInstanceOf(IllegalStateException.class);
    }

    /** [4] 암호문이 한 비트라도 바뀌면 복호화되지 않는다 */
    @Test
    void tamperedCiphertextIsRejected() {
        var v = vault(MASTER, 1);
        var sealed = v.seal(7, KEY);
        byte[] bad = Arrays.copyOf(sealed.ciphertext(), sealed.ciphertext().length);
        bad[0] ^= 1;
        assertThatThrownBy(() -> v.open(7, new ApiKeyVault.Sealed(bad, sealed.iv(), sealed.keyVersion()))).isInstanceOf(IllegalStateException.class);
    }

    /** [5] 마스터 키 버전이 다르면 복호화하지 않는다 */
    @Test
    void aDifferentKeyVersionIsRejected() {
        var sealed = vault(MASTER, 1).seal(7, KEY);
        assertThatThrownBy(() -> vault(MASTER, 2).open(7, sealed)).isInstanceOf(IllegalStateException.class);
    }

    /** [6] 다른 마스터 키로는 복호화되지 않는다 */
    @Test
    void anotherMasterKeyCannotOpenIt() {
        var sealed = vault(MASTER, 1).seal(7, KEY);
        String other = java.util.Base64.getEncoder().encodeToString("ABCDEFGHIJKLMNOPQRSTUVWXYZ012345".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> vault(other, 1).open(7, sealed)).isInstanceOf(IllegalStateException.class);
    }

    /** [7] 마스터 키가 없거나 형식이 틀리면 준비되지 않은 것으로 보고 암호화를 거절한다 (예외 메시지에 키 값 없음) */
    @Test
    void aMissingOrMalformedMasterKeyIsNotReady() {
        for (String bad : new String[]{"", "   ", "not-base64!!", "QUJD"}) {   // "QUJD" 는 3바이트
            var v = vault(bad, 1);
            assertThat(v.isReady()).isFalse();
            assertThatThrownBy(() -> v.seal(7, KEY)).isInstanceOf(IllegalStateException.class).hasMessageNotContaining(KEY).hasMessageNotContaining(bad.isBlank() ? "\u0000" : bad);
        }
        assertThat(ApiKeyVault.isValidMasterKey(MASTER)).isTrue();
        assertThat(ApiKeyVault.isValidMasterKey("QUJD")).isFalse();
        assertThat(ApiKeyVault.isValidMasterKey(null)).isFalse();
    }

    /** [8] 설정 값의 앞뒤 공백과 줄바꿈은 무시한다 (시크릿 값 끝에 줄바꿈이 붙은 경우) */
    @Test
    void whitespaceAroundTheMasterKeyIsIgnored() {
        assertThat(vault(MASTER + "\n", 1).isReady()).isTrue();
    }
}
