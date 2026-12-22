package dev.abandoned.aigame.game.session.repository;

import dev.abandoned.aigame.gemini.support.PromptCapture;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** 개발자 턴 요청 원문 저장소 (turn_prompt). 세션당 최근 {@link #KEEP_TURNS} 턴만 유지. */
@Component
public class TurnPromptStore {
    static final int KEEP_TURNS = 10;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 저장된 호출 1건 (counted 는 아직 계산 전이면 null) */
    public record Stored(int pass, String model, boolean cacheUsed, List<PromptCapture.Part> parts, String countedJson) {}

    private final JdbcTemplate jdbc;

    public TurnPromptStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /**
     * [1] 수집한 호출 저장 (같은 seq 와 패스는 대체) 후 오래된 턴 정리
     */
    public void save(String sessionId, int seq, List<PromptCapture.Pass> passes) {
        if (passes.isEmpty()) return;
        long now = System.currentTimeMillis();
        for (PromptCapture.Pass p : passes) {
            jdbc.update("delete from turn_prompt where session_id = ? and seq = ? and pass = ?", sessionId, seq, p.pass());
            jdbc.update("insert into turn_prompt (session_id, seq, pass, model, cache_used, body, created_at) values (?,?,?,?,?,?,?)",
                    sessionId, seq, p.pass(), p.model(), p.cacheUsed(), gzip(partsJson(p.parts())), now);
        }
        prune(sessionId);
    }

    /**
     * [2] 최근 턴 {@value #KEEP_TURNS} 개를 넘는 오래된 행 삭제
     */
    private void prune(String sessionId) {
        List<Integer> seqs = jdbc.queryForList("select distinct seq from turn_prompt where session_id = ? order by seq desc", Integer.class, sessionId);
        if (seqs.size() <= KEEP_TURNS) return;
        jdbc.update("delete from turn_prompt where session_id = ? and seq <= ?", sessionId, seqs.get(KEEP_TURNS));
    }

    /**
     * [3] 지정 seq 이후 행 삭제 (되감기용)
     */
    public void deleteAfter(String sessionId, int seq) {
        jdbc.update("delete from turn_prompt where session_id = ? and seq > ?", sessionId, seq);
    }

    /**
     * [4] 메시지 하나의 저장분 조회 (패스 오름차순)
     */
    public List<Stored> find(String sessionId, int seq) {
        return jdbc.query("select pass, model, cache_used, body, counted_json from turn_prompt where session_id = ? and seq = ? order by pass",
                (rs, i) -> new Stored(rs.getInt("pass"), rs.getString("model"), rs.getBoolean("cache_used"),
                        parts(gunzip(rs.getBytes("body"))), rs.getString("counted_json")),
                sessionId, seq);
    }

    /**
     * [5] 직접 센 토큰 결과 저장
     */
    public void saveCounted(String sessionId, int seq, int pass, String countedJson) {
        jdbc.update("update turn_prompt set counted_json = ? where session_id = ? and seq = ? and pass = ?", countedJson, sessionId, seq, pass);
    }

    /** [6] 구성 요소 목록의 JSON 직렬화 */
    static String partsJson(List<PromptCapture.Part> parts) {
        ArrayNode a = JsonNodeFactory.instance.arrayNode();
        for (PromptCapture.Part p : parts) {
            ObjectNode n = a.addObject();
            n.put("group", p.group());
            n.put("content", p.content());
            n.put("role", p.role());
            n.put("text", p.text());
        }
        return a.toString();
    }

    /** [7] JSON 에서 구성 요소 목록 복원 */
    static List<PromptCapture.Part> parts(String json) {
        List<PromptCapture.Part> out = new ArrayList<>();
        for (var n : JSON.readTree(json)) {
            out.add(new PromptCapture.Part(n.path("group").asString(""), n.path("content").asInt(0), n.path("role").asString("user"), n.path("text").asString("")));
        }
        return out;
    }

    static byte[] gzip(String text) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (GZIPOutputStream out = new GZIPOutputStream(bytes)) { out.write(text.getBytes(StandardCharsets.UTF_8)); }
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String gunzip(byte[] data) {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(data))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
