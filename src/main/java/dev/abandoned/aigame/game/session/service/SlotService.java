package dev.abandoned.aigame.game.session.service;

import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.game.StoryTexts;
import dev.abandoned.aigame.game.session.entity.GameAutosave;
import dev.abandoned.aigame.game.session.entity.GameMessage;
import dev.abandoned.aigame.game.session.entity.GameSession;
import dev.abandoned.aigame.game.session.logic.GameState;
import dev.abandoned.aigame.game.session.logic.TurnLogic;
import dev.abandoned.aigame.game.session.repository.GameAutosaveRepository;
import dev.abandoned.aigame.game.session.repository.GameMessageRepository;
import dev.abandoned.aigame.game.session.repository.GameSessionRepository;
import dev.abandoned.aigame.game.session.repository.TurnPromptStore;
import dev.abandoned.aigame.game.session.support.SessionGuard;
import dev.abandoned.aigame.vectors.service.VectorService;
import dev.abandoned.aigame.view.ClientViewAssembler;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 저장 슬롯과 자동 저장 관리. 슬롯(1~10)은 기억 포함 게임 전체 복사본이고, 불러오면 복사본으로 새 게임을 만든다 (진행이 저장본을 바꾸지 않음).
 * 자동 저장(슬롯 -1)은 마지막 턴 이전 상태이며 불러오면 해당 게임이 한 턴 되감긴다.
 */
@Service
public class SlotService {
    private static final Logger log = LoggerFactory.getLogger(SlotService.class);
    public static final int SLOT_COUNT = 10;
    public static final int AUTOSAVE = -1;
    private static final JsonNodeFactory F = JsonNodeFactory.instance;

    private final GameSessionService sessionService;
    private final GameSessionRepository sessions;
    private final GameMessageRepository messages;
    private final GameAutosaveRepository autosaves;
    private final VectorService vectors;
    private final ClientViewService views;
    private final TransactionTemplate tx;
    private final TurnPromptStore prompts;
    private final SessionGuard guard;
    private final StoryTexts story;

    public SlotService(GameSessionService sessionService, GameSessionRepository sessions, GameMessageRepository messages,
                       GameAutosaveRepository autosaves, VectorService vectors, ClientViewService views, TransactionTemplate tx,
                       TurnPromptStore prompts, SessionGuard guard, StoryTexts story) {
        this.story = story;
        this.sessionService = sessionService;
        this.sessions = sessions;
        this.messages = messages;
        this.autosaves = autosaves;
        this.vectors = vectors;
        this.views = views;
        this.tx = tx;
        this.prompts = prompts;
        this.guard = guard;
    }

    // ------------------------------------------------------------------ list

    /**
     * [1] 불러오기 화면용 미리보기 목록 (사용 중인 슬롯 + 자동 저장)
     *
     * 미리보기 항목: 프로필, 티어, 마지막 메시지, 시각, 이스터에그 표시. 텍스트는 다른 응답과 동일하게 가린다.
     */
    public ArrayNode list(long userId) {
        ArrayNode result = F.arrayNode();
        List<GameSession> working = sessions.findWorking(userId);
        if (!working.isEmpty()) {
            GameSession latest = working.get(0);
            autosaves.findById(latest.getId()).ifPresent(a ->
                    result.add(preview(AUTOSAVE, latest, GameState.parse(a.getState()), lastContent(latest.getId(), a.getLastSeq()), a.getSavedAt())));
        }
        for (GameSession s : sessions.findByUserIdAndSlotIsNotNull(userId)) {
            result.add(preview(s.getSlot(), s, GameState.parse(s.getState()), lastContent(s.getId(), Integer.MAX_VALUE), s.getUpdatedAt()));
        }
        return result;
    }

    /**
     * [1-1] 지정 순번 이하의 마지막 정상 메시지 본문 조회 (다른 칸과 이전 메시지는 읽지 않음)
     *
     * @return 본문, 없으면 빈 문자열
     */
    private String lastContent(String sessionId, int lastSeq) {
        List<String> found = messages.lastCleanContent(sessionId, lastSeq);
        return found.isEmpty() ? "" : found.get(0);
    }

    /**
     * [2] 슬롯 1건의 미리보기 JSON 생성
     *
     * @param last 미리보기 문장으로 쓸 마지막 정상 메시지 본문 (없으면 빈 문자열)
     */
    private ObjectNode preview(int slot, GameSession session, GameState state, String last, long timestamp) {
        var gate = ClientViewService.gate(session, state);
        ObjectNode n = F.objectNode();
        n.put("slot", slot);
        n.put("sessionId", session.getId());
        n.put("timestamp", timestamp);
        n.set("profile", state.profile().deepCopy());
        ObjectNode status = F.objectNode();
        status.put("tier", state.status().path("tier").asInt(0));
        status.put("vitality", state.status().path("vitality").asDouble(0));
        status.put("neuralStability", state.status().path("neuralStability").asDouble(0));
        n.set("status", status);
        ArrayNode msgs = F.arrayNode();
        msgs.addObject().put("role", "model").put("content", ClientViewAssembler.text(TurnLogic.cleanOldHistory(last), gate));
        n.set("messages", msgs);
        n.put("isEasterEggActive", state.easterEggActive());
        n.put("isRowanEasterEggActive", state.rowanEasterEggActive());
        return n;
    }

    // ------------------------------------------------------------------ save

    /**
     * [3] 게임을 슬롯에 복사 저장 (기존 슬롯 내용 교체) 후 게임 로그에 저장 안내 메시지 추가
     *
     * @return 저장 안내 메시지만 담은 delta 뷰
     * @throws ApiException 슬롯 범위 오류 400, 슬롯 세션을 다시 저장하려 하면 409
     */
    public ObjectNode save(long userId, int slot, String sessionId) {
        checkSlot(slot);
        GameSession source = sessionService.load(userId, sessionId);
        if (source.getSlot() != null) throw ApiException.of(HttpStatus.CONFLICT, "error.slot_direct_save");
        GameState state = GameState.parse(source.getState());
        // 복사는 DB 안에서 처리하므로 전체 메시지를 읽지 않는다. 저장 안내의 순번만 마지막 순번으로 구한다
        Optional<Integer> lastSeq = messages.maxSeq(sessionId);

        String slotId = UUID.randomUUID().toString();
        String modeInfo = state.rowanEasterEggActive() ? "[ RW.X. PROTOCOL ACTIVE ]" : state.easterEggActive() ? "[ NO.X. PROTOCOL ACTIVE ]" : "[ NORMAL MODE ]";
        int seq = lastSeq.map(v -> v + 1).orElse(0);
        GameMessage note = new GameMessage(sessionId, seq, "model",
                story.get(state.language(), "story.slot_saved").replace("{slot}", String.format("%02d", slot)) + "\n" + modeInfo + "\n" + story.get(state.language(), "story.integrity_ok"))
                .status(ClientViewService.snapshot(state.status()).toString()).gate(ClientViewService.gate(source, state).snapshot());

        long t0 = System.nanoTime();
        int[] copied = new int[1];
        tx.executeWithoutResult(s -> {
            sessions.findByUserIdAndSlot(userId, slot).ifPresent(old -> sessionService.deleteSession(userId, old));
            sessions.flush();
            GameSession copy = GameSession.copyOf(source, slotId, slot);
            sessions.save(copy);
            sessions.flush();
            copied[0] = messages.copyAll(sessionId, slotId);
            vectors.copyGame(userId, sessionId, slotId);
            messages.save(note);   // 복사 이후에 저장: 저장본에는 자신의 저장 안내가 들어가면 안 됨
        });
        log.info("슬롯 저장 소요: messages={} 합계={}ms", copied[0], (System.nanoTime() - t0) / 1_000_000);
        return views.delta(source, state, List.of(note), false);
    }

    // ------------------------------------------------------------------ load

    /**
     * [4] 슬롯 불러오기 (복사본으로 새 게임 시작, 기존 진행 게임은 삭제)
     *
     * 슬롯 -1 은 복사 대신 최근 게임을 한 턴 되감는다.
     *
     * @throws ApiException 빈 슬롯이면 404
     */
    public ObjectNode load(long userId, int slot) {
        if (slot == AUTOSAVE) return rewind(userId);
        checkSlot(slot);
        long t0 = System.nanoTime();
        GameSession saved = sessions.findByUserIdAndSlot(userId, slot).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Empty slot."));
        String newId = UUID.randomUUID().toString();
        GameSession copy = GameSession.copyOf(saved, newId, null);
        long t1 = System.nanoTime();
        // 단계별 소요 시간 (ms): 삭제, 메시지 복사, 기억 복사. 메시지 수가 많을수록 어느 단계가 느린지 보려는 측정용 기록 (내용은 남기지 않음)
        long[] step = new long[3];
        int[] copied = new int[1];
        // 삭제 대상 진행 게임이 응답 생성 중이면 409 (삭제 중 새 턴 시작도 차단)
        guard.runExclusive(workingIds(userId), () -> {
            tx.executeWithoutResult(s -> {
                long a = System.nanoTime();
                for (GameSession other : sessions.findWorking(userId)) sessionService.deleteSession(userId, other);
                sessions.flush();
                sessions.save(copy);
                sessions.flush();
                long b = System.nanoTime();
                copied[0] = messages.copyAll(saved.getId(), newId);
                long c = System.nanoTime();
                vectors.copyGame(userId, saved.getId(), newId);
                long d = System.nanoTime();
                step[0] = (b - a) / 1_000_000;
                step[1] = (c - b) / 1_000_000;
                step[2] = (d - c) / 1_000_000;
            });
            return null;
        });
        long t2 = System.nanoTime();
        List<GameMessage> reloaded = messages.findAllOf(newId);
        long t3 = System.nanoTime();
        ObjectNode view = views.view(copy, GameState.parse(copy.getState()), reloaded);
        long t4 = System.nanoTime();
        log.info("슬롯 불러오기 소요: messages={} 슬롯확인={}ms 기존삭제와세션복사={}ms 메시지복사={}ms 기억복사={}ms 트랜잭션합계={}ms 재조회={}ms 화면조립={}ms 응답크기={}자 합계={}ms",
                copied[0], (t1 - t0) / 1_000_000, step[0], step[1], step[2], (t2 - t1) / 1_000_000, (t3 - t2) / 1_000_000, (t4 - t3) / 1_000_000,
                view.toString().length(), (t4 - t0) / 1_000_000);
        return view;
    }

    /** [4-1] 진행 중 게임 세션 ID 목록 (슬롯 제외) */
    private List<String> workingIds(long userId) {
        return sessions.findWorking(userId).stream().map(GameSession::getId).toList();
    }

    /**
     * [5] 자동 저장 시점으로 최근 게임 되감기 (마지막 턴 이전의 상태, 메시지, 장기 기억 복원)
     *
     * @throws ApiException 되감을 자동 저장이 없으면 404
     */
    private ObjectNode rewind(long userId) {
        List<GameSession> working = sessions.findWorking(userId);
        Optional<GameAutosave> auto = working.isEmpty() ? Optional.empty() : autosaves.findById(working.get(0).getId());
        if (auto.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND, "Nothing to rewind.");
        GameSession session = working.get(0);
        GameAutosave a = auto.get();
        // 되감을 게임이 응답 생성 중이면 409
        guard.runExclusive(List.of(session.getId()), () -> {
            tx.executeWithoutResult(s -> {
                messages.deleteAfter(session.getId(), a.getLastSeq());
                prompts.deleteAfter(session.getId(), a.getLastSeq());   // 되감은 턴의 요청 원문도 함께 삭제
                vectors.forgetAfter(userId, session.getId(), a.getSavedAt());
                session.update(a.getState(), a.getTurnNo());
                sessions.save(session);
            });
            return null;
        });
        GameSession reloaded = sessionService.load(userId, session.getId());
        return views.view(reloaded, GameState.parse(reloaded.getState()), messages.findAllOf(reloaded.getId()));
    }

    // ------------------------------------------------------------------ delete

    /**
     * [6] 슬롯 삭제 (슬롯 -1 이면 최근 게임의 자동 저장 삭제)
     */
    public void delete(long userId, int slot) {
        if (slot == AUTOSAVE) {
            List<GameSession> working = sessions.findWorking(userId);
            if (!working.isEmpty()) autosaves.deleteById(working.get(0).getId());
            return;
        }
        checkSlot(slot);
        sessions.findByUserIdAndSlot(userId, slot).ifPresent(old -> tx.executeWithoutResult(s -> sessionService.deleteSession(userId, old)));
    }

    /**
     * [7] 슬롯 번호 검증 (1~SLOT_COUNT)
     *
     * @throws ApiException 범위를 벗어나면 400
     */
    private static void checkSlot(int slot) {
        if (slot < 1 || slot > SLOT_COUNT) throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid slot.");
    }
}
