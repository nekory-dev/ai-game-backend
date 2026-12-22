package dev.abandoned.aigame.vectors.service;

import dev.abandoned.aigame.common.JsFormat;
import dev.abandoned.aigame.vectors.dto.SaveVectorRequest;
import dev.abandoned.aigame.vectors.dto.ScoredMemory;
import dev.abandoned.aigame.vectors.dto.VectorResponse;
import dev.abandoned.aigame.vectors.dto.VectorStats;
import dev.abandoned.aigame.vectors.entity.VectorRecord;
import dev.abandoned.aigame.vectors.repository.VectorRepository;
import dev.abandoned.aigame.vectors.util.VectorMath;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 계정별 벡터 기억(RAG) 서비스. int8 양자화 임베딩 저장과 코사인 검색. 조회는 읽기 전용 트랜잭션, 변경은 쓰기 트랜잭션. */
@Service
public class VectorService {

    private static final Logger log = LoggerFactory.getLogger(VectorService.class);

    private final VectorRepository vectors;

    public VectorService(VectorRepository vectors) {
        this.vectors = vectors;
    }

    /**
     * [1] 벡터 양자화 후 저장 (같은 키면 갱신)
     *
     * 임베딩 int8 양자화 후 upsert.
     */
    @Transactional
    public void save(long userId, SaveVectorRequest r) {
        double[] values = r.embedding().stream().mapToDouble(Double::doubleValue).toArray();
        VectorMath.Quantized q = VectorMath.quantize(values);
        vectors.upsert(userId, r.gameId(), r.id(), r.role(), r.content(), q.values(), q.scale(), r.timestamp().longValue());
    }

    /**
     * [2] 한 게임의 기억 전체를 다른 게임으로 복사 (저장 슬롯용)
     */
    @Transactional
    public void copyGame(long userId, String fromGameId, String toGameId) {
        vectors.copyGame(userId, fromGameId, toGameId);
    }

    /**
     * [3] 기준 시각 이후 기억 삭제 (되돌리기)
     */
    @Transactional
    public void forgetAfter(long userId, String gameId, long after) {
        vectors.deleteAfter(userId, gameId, after);
    }

    /**
     * [4] 한 게임의 기억을 코사인 점수 내림차순으로 검색 (동점이면 최신 우선)
     *
     * <p>threshold 이상만 후보로 삼아 점수 내림차순, 동점이면 최신순 정렬. margin 이 있으면 최고 점수 대비 컷오프 적용 후 limit 개 반환.
     * 로그에는 점수 프로필만 남긴다.
     *
     * @param threshold 반환 대상 최소 점수
     * @param margin 지정 시 최고 점수보다 margin 넘게 낮은 결과도 제외 (강한 일치에 약한 결과가 섞이지 않게 함)
     */
    @Transactional(readOnly = true)
    public List<VectorResponse> search(long userId, String gameId, double[] query, int limit, double threshold, Double margin) {
        record Scored(VectorRecord row, double score) {}
        List<Scored> scored = new ArrayList<>();
        List<Double> allScores = new ArrayList<>();
        for (VectorRecord row : vectors.findByIdUserIdAndIdGameId(userId, gameId)) {
            double score = VectorMath.cosine(query, row.getEmbedding());
            if (!Double.isNaN(score)) allScores.add(score);
            if (score >= threshold) scored.add(new Scored(row, score));
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed()
                .thenComparing(Comparator.comparingLong((Scored s) -> s.row().getRecordedAt()).reversed()));
        if (margin != null && !scored.isEmpty()) {
            double floor = scored.get(0).score() - margin;
            scored.removeIf(s -> s.score() < floor);
        }
        List<VectorResponse> hits = scored.stream().limit(limit).map(s -> VectorResponse.of(s.row())).toList();
        logScores(gameId, allScores, threshold, margin, hits.size());
        return hits;
    }

    /**
     * [4-1] 제외 조건을 점수 기준과 개수 제한보다 먼저 적용하는 기억 검색 (점수 포함 결과)
     *
     * <p>제외된 기억은 최고 점수 계산과 margin 컷오프에 들어가지 않는다. 최근 대화 기록에 이미 있는 턴이 최고점을 차지해
     * 오래된 관련 기억을 밀어내는 일을 막는다.
     * <p>제외 조건 통과분만 후보로 삼아 threshold, margin, limit 순으로 적용. 로그에는 점수 프로필과 제외 건수만 남긴다.
     *
     * @param excludeContent 기억 본문이 true 면 후보에서 제외 (null 이면 제외 없음)
     */
    @Transactional(readOnly = true)
    public List<ScoredMemory> searchMemories(long userId, String gameId, double[] query, int limit, double threshold, Double margin,
                                             Predicate<String> excludeContent) {
        record Scored(VectorRecord row, double score) {}
        List<Scored> scored = new ArrayList<>();
        List<Double> allScores = new ArrayList<>();
        int excluded = 0;
        for (VectorRecord row : vectors.findByIdUserIdAndIdGameId(userId, gameId)) {
            if (excludeContent != null && excludeContent.test(row.getContent())) {
                excluded++;
                continue;
            }
            double score = VectorMath.cosine(query, row.getEmbedding());
            if (!Double.isNaN(score)) allScores.add(score);
            if (score >= threshold) scored.add(new Scored(row, score));
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed()
                .thenComparing(Comparator.comparingLong((Scored s) -> s.row().getRecordedAt()).reversed()));
        if (margin != null && !scored.isEmpty()) {
            double floor = scored.get(0).score() - margin;
            scored.removeIf(s -> s.score() < floor);
        }
        List<ScoredMemory> hits = scored.stream().limit(limit)
                .map(s -> new ScoredMemory(s.row().getId().getVectorId(), s.row().getRole(), s.row().getContent(), s.score())).toList();
        logScores(gameId, allScores, threshold, margin, hits.size());
        if (excluded > 0) log.info("RAG search game={} excludedAsRecent={}", gameId, excluded);
        return hits;
    }

    /**
     * [4-2] 검색 점수 프로필 로그 (상위 5개 점수, 후보 수, 반환 수)
     *
     * <p>본문은 절대 기록하지 않는다. 실제 플레이로 threshold 와 margin 을 조정하기 위한 용도.
     */
    private static void logScores(String gameId, List<Double> allScores, double threshold, Double margin, int returned) {
        if (!log.isInfoEnabled()) return;
        String top = allScores.stream().sorted(Comparator.reverseOrder()).limit(5)
                .map(s -> String.format(Locale.ROOT, "%.3f", s)).collect(Collectors.joining(", "));
        log.info("RAG search game={} candidates={} topScores=[{}] threshold={} margin={} returned={}",
                gameId, allScores.size(), top, threshold, margin, returned);
    }

    /**
     * [5] 기억 통계 조회 (role 별 건수, 추정 총 크기)
     *
     * <p>총 크기는 임베딩 바이트 + 원본 JSON.stringify 결과 길이로 계산한다.
     *
     * @param gameIdOrNull null 이면 사용자 전체
     */
    @Transactional(readOnly = true)
    public VectorStats stats(long userId, String gameIdOrNull) {
        List<VectorRecord> rows = gameIdOrNull != null
                ? vectors.findByIdUserIdAndIdGameId(userId, gameIdOrNull)
                : vectors.findByIdUserId(userId);
        int modelCount = 0, userCount = 0;
        long totalSize = 0;
        for (VectorRecord r : rows) {
            if ("model".equals(r.getRole())) modelCount++; else userCount++;
            // 임베딩 바이트 + JSON.stringify 결과 길이 (embedding 은 빈 배열 기준)
            String json = "{\"id\":" + JsFormat.quote(r.getId().getVectorId())
                    + ",\"gameId\":" + JsFormat.quote(r.getId().getGameId())
                    + ",\"role\":" + JsFormat.quote(r.getRole())
                    + ",\"content\":" + JsFormat.quote(r.getContent())
                    + ",\"scale\":" + JsFormat.number(r.getScale())
                    + ",\"timestamp\":" + JsFormat.number(r.getRecordedAt())
                    + ",\"embedding\":[]}";
            totalSize += r.getEmbedding().length + json.length();
        }
        return new VectorStats(rows.size(), modelCount, userCount, rows.size(), totalSize);
    }

    /**
     * [6] 기억 목록 조회 (최신순)
     *
     * @param gameIdOrNull null 이면 전체 게임
     */
    @Transactional(readOnly = true)
    public List<VectorResponse> list(long userId, String gameIdOrNull) {
        List<VectorRecord> rows = gameIdOrNull != null
                ? vectors.findByIdUserIdAndIdGameIdOrderByRecordedAtDesc(userId, gameIdOrNull)
                : vectors.findByIdUserIdOrderByRecordedAtDesc(userId);
        return rows.stream().map(VectorResponse::of).toList();
    }

    /**
     * [7] 기억 단건 삭제
     */
    @Transactional
    public void delete(long userId, String gameId, String id) {
        vectors.deleteOne(userId, gameId, id);
    }

    /**
     * [8] 한 게임의 기억 삭제, gameIdOrNull 이 null 또는 빈 값이면 사용자 전체 삭제
     */
    @Transactional
    public void clear(long userId, String gameIdOrNull) {
        if (gameIdOrNull != null && !gameIdOrNull.isEmpty()) vectors.deleteGame(userId, gameIdOrNull);
        else vectors.deleteAllOf(userId);
    }

    /**
     * [9] 게임 id 변경
     *
     * <p>같은 id 면 아무것도 하지 않는다. 대상 게임의 충돌 행을 먼저 지운 뒤 이동한다.
     */
    @Transactional
    public void rename(long userId, String oldGameId, String newGameId) {
        if (oldGameId.equals(newGameId)) return;
        vectors.deleteCollisions(userId, oldGameId, newGameId);
        vectors.moveGame(userId, oldGameId, newGameId);
    }

    /**
     * [10] 존재하지 않는 게임의 기억 중 olderThanMillis(epoch ms) 보다 오래된 것 삭제
     *
     * @return 삭제 건수
     */
    @Transactional
    public int purgeOrphans(long olderThanMillis) {
        return vectors.purgeOrphans(olderThanMillis);
    }

    /**
     * [11] currentTempIdOrNull 을 제외한 임시 게임(temp_ 접두) 기억 삭제 (null 이면 전부)
     */
    @Transactional
    public void purgeTemp(long userId, String currentTempIdOrNull) {
        vectors.purgeTemp(userId, currentTempIdOrNull == null ? "" : currentTempIdOrNull);
    }
}
