package dev.abandoned.aigame.vectors.controller;

import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.security.AuthUser;
import dev.abandoned.aigame.vectors.dto.PurgeRequest;
import dev.abandoned.aigame.vectors.dto.RenameRequest;
import dev.abandoned.aigame.vectors.dto.SaveVectorRequest;
import dev.abandoned.aigame.vectors.dto.SearchRequest;
import dev.abandoned.aigame.vectors.dto.VectorResponse;
import dev.abandoned.aigame.vectors.dto.VectorStats;
import dev.abandoned.aigame.vectors.service.VectorService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 장기 기억(벡터) REST API. 모든 경로는 로그인 사용자 본인 데이터만 대상으로 한다. */
@RestController
@RequestMapping("/api/vectors")
public class VectorsController {

    private final VectorService vectors;

    public VectorsController(VectorService vectors) {
        this.vectors = vectors;
    }

    /**
     * [1] POST /api/vectors 벡터 저장 (같은 키면 갱신)
     *
     * @return {ok: true}
     */
    @PostMapping
    Map<String, Boolean> save(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody SaveVectorRequest body) {
        vectors.save(user.id(), body);
        return Map.of("ok", true);
    }

    /**
     * [2] POST /api/vectors/search 코사인 유사도 검색
     *
     * <p>limit 기본 3, threshold 기본 0.7. limit 은 1~50 정수만 허용.
     *
     * @return {records: [...]} 유사도 높은 순 목록
     * @throws ApiException limit 이 정수가 아니거나 범위를 벗어나면 400
     */
    @PostMapping("/search")
    VectorResponse.Listing search(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody SearchRequest b) {
        double limitD = b.limit() == null ? 3 : b.limit();
        if (limitD != Math.rint(limitD) || limitD < 1 || limitD > 50) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "limit: Invalid input: expected integer between 1 and 50");
        }
        double threshold = b.threshold() == null ? 0.7 : b.threshold();
        double[] query = b.embedding().stream().mapToDouble(Double::doubleValue).toArray();
        List<VectorResponse> records = vectors.search(user.id(), b.gameId(), query, (int) limitD, threshold, b.margin());
        return new VectorResponse.Listing(records);
    }

    /**
     * [3] GET /api/vectors/stats 벡터 통계 조회
     *
     * @param gameId 지정 시 해당 게임만, 생략 시 전체
     */
    @GetMapping("/stats")
    VectorStats stats(@AuthenticationPrincipal AuthUser user, @RequestParam(required = false) String gameId) {
        return vectors.stats(user.id(), gameId);
    }

    /**
     * [4] GET /api/vectors 벡터 목록 조회 (최신순)
     *
     * @param gameId 지정 시 해당 게임만, 생략 시 전체
     */
    @GetMapping
    VectorResponse.Listing list(@AuthenticationPrincipal AuthUser user, @RequestParam(required = false) String gameId) {
        return new VectorResponse.Listing(vectors.list(user.id(), gameId));
    }

    /**
     * [5] DELETE /api/vectors/{gameId}/{id} 벡터 단건 삭제
     */
    @DeleteMapping("/{gameId}/{id}")
    Map<String, Boolean> deleteOne(@AuthenticationPrincipal AuthUser user, @PathVariable String gameId, @PathVariable String id) {
        vectors.delete(user.id(), gameId, id);
        return Map.of("ok", true);
    }

    /**
     * [6] DELETE /api/vectors 벡터 삭제
     *
     * @param gameId 지정 시 해당 게임만, 생략 또는 빈 값이면 사용자 전체
     */
    @DeleteMapping
    Map<String, Boolean> clear(@AuthenticationPrincipal AuthUser user, @RequestParam(required = false) String gameId) {
        vectors.clear(user.id(), gameId);
        return Map.of("ok", true);
    }

    /**
     * [7] POST /api/vectors/rename 게임 id 변경
     */
    @PostMapping("/rename")
    Map<String, Boolean> rename(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody RenameRequest b) {
        vectors.rename(user.id(), b.oldGameId(), b.newGameId());
        return Map.of("ok", true);
    }

    /**
     * [8] POST /api/vectors/purge-temp 임시 게임 벡터 정리 (현재 임시 게임 제외)
     *
     * <p>요청 본문은 선택.
     */
    @PostMapping("/purge-temp")
    Map<String, Boolean> purgeTemp(@AuthenticationPrincipal AuthUser user, @RequestBody(required = false) PurgeRequest b) {
        vectors.purgeTemp(user.id(), b == null ? null : b.currentTempId());
        return Map.of("ok", true);
    }
}
