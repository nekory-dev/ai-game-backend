package dev.abandoned.aigame.game.session.controller;

import static org.assertj.core.api.Assertions.assertThat;

import dev.abandoned.aigame.game.session.entity.GameMessage;
import dev.abandoned.aigame.support.ApiTestBase;
import dev.abandoned.aigame.support.FakeGeminiConfig;
import dev.abandoned.aigame.game.session.repository.GameMessageRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/** 슬롯 미리보기용 쿼리(lastCleanContent)가 기존 규칙(전체 메시지를 읽어 순번 이하의 마지막 정상 메시지 선택)과 같은 결과를 내는지 검증 */
@Import(FakeGeminiConfig.class)
class SlotPreviewQueryTest extends ApiTestBase {

    @Autowired GameMessageRepository messages;

    private static final Map<String, Object> ALEX = Map.of("name", "Alex", "age", "22", "gender", "남성", "tier", "45 (용병)",
            "cyberware", "샘플 임플란트", "background", "배경", "initialTier", 45);

    /** 기존 규칙: 순번 이하 메시지 중 오류가 아닌 마지막 본문 (없으면 빈 문자열) */
    private static String oldRule(List<GameMessage> all, int lastSeq) {
        String last = "";
        for (GameMessage m : all) if (m.getSeq() <= lastSeq && !m.isError()) last = m.getContent();
        return last;
    }

    /** [1] 순번 상한별로 기존 규칙과 같은 메시지를 고르는지 (빈 순번, 오류, 역할 혼합, 메시지 없는 세션 포함) */
    @Test
    void theNewQueryPicksTheSameMessageAsTheOldRule() throws Exception {
        var u = newUser();
        var res = as(u, jsonBody(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/game/sessions"), Map.of("profile", ALEX))).andReturn();
        String id = json.readTree(res.getResponse().getContentAsString()).get("sessionId").stringValue();
        int base = messages.findAllOf(id).stream().mapToInt(GameMessage::getSeq).max().orElse(0);
        // 순번 사이를 띄우고, 오류와 사용자 역할, 마지막이 오류인 경우를 섞는다
        messages.save(new GameMessage(id, base + 2, "user", "사용자 입력"));
        messages.save(new GameMessage(id, base + 3, "model", "서사 하나"));
        messages.save(new GameMessage(id, base + 5, "model", "오류 서사").error(true));
        messages.save(new GameMessage(id, base + 6, "model", "서사 둘"));
        messages.save(new GameMessage(id, base + 9, "model", "마지막 오류").error(true));
        messages.flush();

        List<GameMessage> all = messages.findAllOf(id);
        int checked = 0;
        for (int lastSeq = -1; lastSeq <= base + 12; lastSeq++) {
            List<String> got = messages.lastCleanContent(id, lastSeq);
            assertThat(got.isEmpty() ? "" : got.get(0)).as("lastSeq=" + lastSeq).isEqualTo(oldRule(all, lastSeq));
            checked++;
        }
        List<String> max = messages.lastCleanContent(id, Integer.MAX_VALUE);
        assertThat(max.isEmpty() ? "" : max.get(0)).isEqualTo(oldRule(all, Integer.MAX_VALUE)).isEqualTo("서사 둘");
        assertThat(messages.lastCleanContent("00000000-0000-0000-0000-000000000000", Integer.MAX_VALUE)).as("메시지가 없는 세션은 빈 목록").isEmpty();
        assertThat(checked).isGreaterThan(10);
    }
}
