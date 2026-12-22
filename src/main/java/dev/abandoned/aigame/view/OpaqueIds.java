package dev.abandoned.aigame.view;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HexFormat;
import java.util.Optional;

/**
 * 잠긴 캐릭터를 대신하는 불투명 id 생성 (응답에 "noa" 가 노출되지 않게 함). salt 기준으로 세션 안에서는 같은 값,
 * 세션 사이에서는 다른 값.
 */
public final class OpaqueIds {
    private OpaqueIds() {}

    /**
     * [1] 불투명 id 생성 (SHA-256 해시 앞 4바이트, npc_ 접두사)
     *
     * @param salt 세션별 salt
     * @param realId 실제 캐릭터 id
     */
    public static String of(String salt, String realId) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest((salt + ":" + realId).getBytes(StandardCharsets.UTF_8));
            return "npc_" + HexFormat.of().formatHex(digest, 0, 4);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // SHA-256 은 모든 JVM 필수 알고리즘
        }
    }

    /**
     * [2] 클라이언트가 되돌려 보낸 불투명 id 의 실제 id 복원
     *
     * @param candidates 후보 실제 id 목록
     * @return 후보 중 일치하는 id, 없으면 빈 Optional
     */
    public static Optional<String> resolve(String salt, String opaqueId, Collection<String> candidates) {
        return candidates.stream().filter(real -> of(salt, real).equals(opaqueId)).findFirst();
    }
}
