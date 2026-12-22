package dev.abandoned.aigame.userkey;

import dev.abandoned.aigame.config.AppProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * 이용자 API 키 암호화와 복호화 (AES-256-GCM). 마스터 키는 base64 32바이트이며 Secret Manager 에서 주입된다.
 * 저장마다 12바이트 난수 IV 를 새로 만들고, 사용자 id 를 AAD 로 묶어 다른 사용자의 행으로 옮겨 붙이면 복호화가 실패한다.
 * 키 값과 마스터 키는 로그와 예외 메시지에 남기지 않는다.
 */
@Component
public class ApiKeyVault {
    private static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    /** 암호화 결과 (암호문은 인증 태그 포함). */
    public record Sealed(byte[] ciphertext, byte[] iv, int keyVersion) {}

    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec masterKey;
    private final int keyVersion;

    public ApiKeyVault(AppProperties props) {
        this.masterKey = parse(props.getUserKey().getEncryptionKey());
        this.keyVersion = props.getUserKey().getKeyVersion();
    }

    /**
     * [1] 마스터 키 형식 판정 (base64 디코딩 후 32바이트)
     *
     * @param base64 설정에서 읽은 마스터 키 문자열
     */
    public static boolean isValidMasterKey(String base64) {
        return parse(base64) != null;
    }

    /** [2] 마스터 키 사용 가능 여부 */
    public boolean isReady() {
        return masterKey != null;
    }

    /**
     * [3] 평문 키 암호화
     *
     * @param userId AAD 로 묶을 사용자 id
     * @throws IllegalStateException 마스터 키가 없거나 형식이 틀릴 때 (메시지에 키 값 없음)
     */
    public Sealed seal(long userId, String plain) {
        requireReady();
        byte[] iv = new byte[IV_BYTES];
        random.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, masterKey, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aad(userId));
            return new Sealed(cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8)), iv, keyVersion);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("API 키 암호화에 실패했습니다.");
        }
    }

    /**
     * [4] 암호문 복호화
     *
     * @param userId 암호화 때와 같아야 하는 AAD 사용자 id
     * @throws IllegalStateException 마스터 키 부재, 키 버전 불일치, 변조나 다른 사용자 행일 때 (원인을 메시지에 구분해 담지 않음)
     */
    public String open(long userId, Sealed sealed) {
        requireReady();
        if (sealed.keyVersion() != keyVersion) throw new IllegalStateException("저장된 API 키의 암호화 키 버전이 현재와 다릅니다.");
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, masterKey, new GCMParameterSpec(TAG_BITS, sealed.iv()));
            cipher.updateAAD(aad(userId));
            return new String(cipher.doFinal(sealed.ciphertext()), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("API 키 복호화에 실패했습니다.");
        }
    }

    private void requireReady() {
        if (masterKey == null) throw new IllegalStateException("API 키 암호화 키가 설정되지 않았거나 형식이 올바르지 않습니다.");
    }

    private static byte[] aad(long userId) {
        return ("user-key:" + userId).getBytes(StandardCharsets.UTF_8);
    }

    private static SecretKeySpec parse(String base64) {
        if (base64 == null || base64.isBlank()) return null;
        try {
            byte[] raw = Base64.getDecoder().decode(base64.trim());
            return raw.length == KEY_BYTES ? new SecretKeySpec(raw, "AES") : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
