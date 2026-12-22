package dev.abandoned.aigame.game.session.service;

import dev.abandoned.aigame.budget.UsageRecorder;
import dev.abandoned.aigame.config.AppProperties;
import dev.abandoned.aigame.game.GameData;
import dev.abandoned.aigame.game.session.entity.GameSession;
import dev.abandoned.aigame.game.session.logic.GameState;
import dev.abandoned.aigame.game.session.repository.GameSessionRepository;
import dev.abandoned.aigame.game.session.support.BackgroundWork;
import dev.abandoned.aigame.gemini.service.GeminiService;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * 오래된 서사 로그를 장기 기억 1건으로 요약 (플레이 진행과 병행). 요약은 완료 후 세션에 추가.
 * 요약이 실패하면 원본 로그를 실시간 로그 앞에 되돌려 다음 턴에 재시도.
 * 압축 기억이 상한을 넘으면 가장 오래된 2건을 병합해 프롬프트에 들어가는 총량을 고정.
 * 그 사이 다른 턴이 세션을 저장했으면 최신 상태 위에 다시 적용 (최대 ATTEMPTS 회).
 */
@Component
public class MemoryCompressor {
    private static final Logger log = LoggerFactory.getLogger(MemoryCompressor.class);
    private static final int ATTEMPTS = 5;
    private static final int MAX_MERGE_ROUNDS = 3;   // 한 번의 압축 뒤 이어서 병합하는 최대 횟수 (상한을 넘어 쌓인 기존 게임 대응)

    private final GeminiService gemini;
    private final GameSessionRepository sessions;
    private final BackgroundWork background;
    private final TransactionTemplate tx;
    private final AppProperties props;
    private final UsageRecorder usageRecorder;
    private final GameData data;

    public MemoryCompressor(GeminiService gemini, GameSessionRepository sessions, BackgroundWork background, TransactionTemplate tx,
                            AppProperties props, UsageRecorder usageRecorder, GameData data) {
        this.gemini = gemini;
        this.sessions = sessions;
        this.background = background;
        this.tx = tx;
        this.props = props;
        this.usageRecorder = usageRecorder;
        this.data = data;
    }

    /**
     * [1] 로그 압축 요약 예약 (백그라운드)
     *
     * 요약 성공 시 세션에 추가한 뒤 병합 필요 여부를 확인하고, 실패(예외, 빈 응답)하면 원본 로그를 되돌린다.
     *
     * @param userId 비용 기록 대상 사용자
     * @param sessionId 대상 게임 세션 ID
     * @param logs 요약할 오래된 서사 로그
     */
    public void schedule(long userId, String sessionId, ArrayNode logs) {
        background.run("compress", () -> {
            String summary = usable(userId, sessionId, UsageRecorder.PASS_COMPRESS, () -> gemini.summarizeForMemory(logs, languageOf(sessionId)));
            if (summary == null) {
                log.warn("Compression of session {} failed, the {} logs go back to the live log", sessionId, logs.size());
                if (!store(sessionId, state -> restoreLogs(state, logs))) log.warn("Could not restore the logs of session {}", sessionId);
                return;
            }
            if (!store(sessionId, state -> appendSummary(state, summary))) {
                log.warn("Could not store the compressed memory of session {}", sessionId);
                return;
            }
            mergeIfNeeded(userId, sessionId);
        });
    }

    /**
     * [1-1] 게임 언어 조회 (요약과 병합도 게임 언어로 작성). 세션을 못 읽으면 기본 언어.
     */
    private String languageOf(String sessionId) {
        try {
            return sessions.findById(sessionId).map(s -> GameState.parse(s.getState()).language()).orElse(GameState.DEFAULT_LANGUAGE);
        } catch (RuntimeException e) {
            return GameState.DEFAULT_LANGUAGE;
        }
    }

    /**
     * [2] 모델 호출 결과 검증과 비용 기록
     *
     * 호출이 끝난 즉시 사용량을 기록한다 (본문이 비어 못 쓰게 된 호출도 비용은 나갔으므로 기록).
     *
     * @param passNo 기록할 패스 번호 (압축 요약 또는 압축 병합)
     * @return 사용 가능한 본문, 예외나 빈 응답이나 실패 문구면 null
     */
    private String usable(long userId, String sessionId, int passNo, Supplier<GeminiService.Generated> call) {
        try {
            GeminiService.Generated generated = call.get();
            usageRecorder.record(userId, sessionId, passNo, data.statusModel(), generated.usage());
            String text = generated.text();
            if (text == null || text.isBlank() || text.equals(GeminiService.COMPRESS_FAILED)) return null;
            return text;
        } catch (RuntimeException e) {
            log.warn("Memory model call failed: {}", e.getMessage());
            return null;
        }
    }

    /**
     * [3] 압축 기억이 상한을 넘으면 가장 오래된 2건 병합 반복
     *
     * 병합이 실패하면 그대로 두고 다음 압축 때 다시 시도한다.
     */
    private void mergeIfNeeded(long userId, String sessionId) {
        int max = Math.max(1, props.getMemory().getMaxCompressed());
        for (int round = 0; round < MAX_MERGE_ROUNDS; round++) {
            List<String> memories = compressedOf(sessionId);
            if (memories.size() <= max) return;
            String first = memories.get(0);
            String second = memories.get(1);
            ArrayNode pair = JsonNodeFactory.instance.arrayNode();
            pair.add(first);
            pair.add(second);
            String merged = usable(userId, sessionId, UsageRecorder.PASS_MERGE, () -> gemini.mergeMemories(pair, props.getMemory().getMergedChars(), languageOf(sessionId)));
            if (merged == null) {
                log.warn("Merge of the compressed memories of session {} failed, it is tried again next time", sessionId);
                return;
            }
            if (!store(sessionId, state -> replaceOldest(state, first, second, merged))) return;
        }
    }

    /**
     * [4] 세션의 압축 기억 목록 조회 (없으면 빈 목록)
     */
    private List<String> compressedOf(String sessionId) {
        GameSession session = sessions.findById(sessionId).orElse(null);
        if (session == null) return List.of();
        List<String> out = new ArrayList<>();
        JsonNode list = GameState.parse(session.getState()).status().path("compressedMemories");
        if (list.isArray()) for (JsonNode m : list) out.add(m.asString(""));
        return out;
    }

    /**
     * [5] 최신 세션에 변경 적용 후 저장 (낙관적 락 충돌 시 재시도)
     *
     * 세션이 삭제됐으면 저장 취소. turnNo 는 유지.
     *
     * @param mutation 상태를 고치고 실제로 고쳤는지 반환
     * @return 변경이 저장됐으면 true (세션 없음, 변경 없음, 재시도 소진은 false)
     */
    private boolean store(String sessionId, Predicate<GameState> mutation) {
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                Boolean saved = tx.execute(s -> {
                    GameSession session = sessions.findById(sessionId).orElse(null);
                    if (session == null) return false;     // 그 사이 게임이 삭제된 경우
                    GameState state = GameState.parse(session.getState());
                    if (!mutation.test(state)) return false;
                    session.update(state.toJson(), session.getTurnNo());
                    sessions.saveAndFlush(session);
                    return true;
                });
                return Boolean.TRUE.equals(saved);
            } catch (OptimisticLockingFailureException e) {
                log.debug("Session {} changed while its memory was compressed, trying again ({}/{})", sessionId, attempt, ATTEMPTS);
            }
        }
        return false;
    }

    /** [6] 압축 기억 목록 끝에 요약 추가 */
    private static boolean appendSummary(GameState state, String summary) {
        ArrayNode memories = memoriesOf(state);
        memories.add(summary);
        state.status().set("compressedMemories", memories);
        return true;
    }

    /** [7] 실시간 서사 로그 맨 앞에 원본 로그 복구 (다음 턴에 20줄 이상이 되어 압축 재시도) */
    private static boolean restoreLogs(GameState state, ArrayNode logs) {
        ArrayNode restored = JsonNodeFactory.instance.arrayNode();
        restored.addAll(logs);
        JsonNode current = state.status().path("narrativeLog");
        if (current.isArray()) restored.addAll((ArrayNode) current);
        state.status().set("narrativeLog", restored);
        return true;
    }

    /**
     * [8] 가장 오래된 2건을 병합본 1건으로 교체
     *
     * 앞 2건이 병합 요청 때 내용과 다르면(그 사이 변경) 아무것도 하지 않는다.
     */
    private static boolean replaceOldest(GameState state, String first, String second, String merged) {
        ArrayNode memories = memoriesOf(state);
        if (memories.size() < 2 || !memories.get(0).asString("").equals(first) || !memories.get(1).asString("").equals(second)) return false;
        ArrayNode next = JsonNodeFactory.instance.arrayNode();
        next.add(merged);
        for (int i = 2; i < memories.size(); i++) next.add(memories.get(i));
        state.status().set("compressedMemories", next);
        return true;
    }

    /** [9] 상태의 압축 기억 배열 조회 (없으면 새 배열) */
    private static ArrayNode memoriesOf(GameState state) {
        JsonNode current = state.status().path("compressedMemories");
        return current.isArray() ? (ArrayNode) current : JsonNodeFactory.instance.arrayNode();
    }
}
