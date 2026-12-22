package dev.abandoned.aigame.view;

import dev.abandoned.aigame.game.CharacterNames;
/**
 * 플레이어에게 공개할 정보의 단일 판정 기준. 임계값은 호감도 수치.
 *
 * Noa의 티어는 다른 능력치와 같은 시점 (300) 에 공개. 잠금 판정은 이 클래스만 사용할 것.
 */
public final class GateRules {
    private GateRules() {}

    public static final int NOA_NAME = 150;
    public static final int NOA_STATS = 300;        // 나이, 성별, 티어
    public static final int NOA_PERSONALITY = 500;  // 외모, 성격, 초상화
    public static final int NOA_JOB_GEAR = 700;
    public static final int NOA_ORIGIN = 900;       // 출신, 배경 앞부분
    public static final int NOA_FULL = 1000;        // 배경 전체, 관계
    public static final int ROWAN_PROMOTION = 300;
    public static final int ECHO_REVEAL = 800;

    public static final String NOA_NAME_REVEALED = "NOA_NAME_REVEALED";
    public static final String ROWAN_LOVER_DECEASED = "ROWAN_LOVER_DECEASED";
    public static final String ECHO_ENCOUNTERED = "ECHO_ENCOUNTERED";
    public static final String ECHO_REVEALED = "ECHO_REVEALED";

    /**
     * [1] 게임 시작 시 허용하는 최대 호감도 조회
     *
     * 스토리 자체의 상한 보정 (StatusMergeService) 은 모델 출력에만 적용되므로, 클라이언트가 보낸 시작값도
     * 같은 관문을 지켜야 함: NOA_NAME_REVEALED 이전 이름 공개 금지, Victor 사망 이전 Rowan 승진 금지, 정체 공개 이전 Echo 금지.
     *
     * @param id 캐릭터 id (noa, rowan, echo 외에는 1000)
     * @return 시작 호감도 상한
     */
    public static int maxStartingAffinity(String id) {
        return switch (id) {
            case "noa" -> NOA_NAME - 1;
            case "rowan" -> ROWAN_PROMOTION - 1;
            case "echo" -> ECHO_REVEAL - 1;
            default -> 1000;
        };
    }

    /** [2] Noa 정보 공개 판정: 플레이어가 Noa면 항상 공개, 호감도가 임계값 이상이면 공개, Rowan 이스터에그 중에는 다시 잠금 */
    private static boolean noaAt(GateState s, int threshold) {
        if (s.playerIsNoa()) return true;
        return !s.rowanEggActive() && s.affinityOf("noa") >= threshold;
    }

    /** [3] Noa 이름 공개 판정 (NOA_NAME_REVEALED 마일스톤 또는 호감도 NOA_NAME 이상, Rowan 이스터에그 중에는 잠금) */
    public static boolean noaNameUnlocked(GateState s) {
        if (s.playerIsNoa()) return true;
        return !s.rowanEggActive() && (s.has(NOA_NAME_REVEALED) || s.affinityOf("noa") >= NOA_NAME);
    }

    public static boolean noaStatsUnlocked(GateState s) { return noaAt(s, NOA_STATS); }
    public static boolean noaTierUnlocked(GateState s) { return noaStatsUnlocked(s); }
    public static boolean noaPersonalityUnlocked(GateState s) { return noaAt(s, NOA_PERSONALITY); }
    public static boolean noaPortraitUnlocked(GateState s) { return noaAt(s, NOA_PERSONALITY); }
    public static boolean noaJobGearUnlocked(GateState s) { return noaAt(s, NOA_JOB_GEAR); }
    public static boolean noaOriginUnlocked(GateState s) { return noaAt(s, NOA_ORIGIN); }
    public static boolean noaFullUnlocked(GateState s) { return noaAt(s, NOA_FULL); }

    /** [4] Rowan 승진 (밀리텍 이사) 공개 판정: Victor 사망 마일스톤 이후 호감도 300 이상 */
    public static boolean rowanPromoted(GateState s) {
        return s.has(ROWAN_LOVER_DECEASED) && s.affinityOf("rowan") >= ROWAN_PROMOTION;
    }

    public static boolean victorDeathKnown(GateState s) { return s.has(ROWAN_LOVER_DECEASED); }

    /** [5] Echo 노출 판정: 플레이어가 Alex일 때만 존재, 조우한 뒤에만 노출 */
    public static boolean echoVisible(GateState s) {
        return CharacterNames.isAlex(s.playerName()) && (s.has(ECHO_ENCOUNTERED) || s.has(ECHO_REVEALED));
    }

    /** [5-1] 갤러리의 Echo 항목 노출 판정: 플레이어가 Alex이면 처음부터 노출 (일러스트별 공개 시점은 gallery.json 의 images[].unlock) */
    public static boolean echoGalleryVisible(GateState s) {
        return CharacterNames.isAlex(s.playerName());
    }

    /** [6] Echo 정체 공개 판정: 노출 상태에서 ECHO_REVEALED 마일스톤 또는 호감도 ECHO_REVEAL 이상 */
    public static boolean echoRevealed(GateState s) {
        return echoVisible(s) && (s.has(ECHO_REVEALED) || s.affinityOf("echo") >= ECHO_REVEAL);
    }
}
