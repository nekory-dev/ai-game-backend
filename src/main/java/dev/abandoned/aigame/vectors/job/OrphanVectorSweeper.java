package dev.abandoned.aigame.vectors.job;

import dev.abandoned.aigame.vectors.service.VectorService;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 게임이 사라진 뒤 남은 장기 기억을 매일 새벽 정리하는 작업.
 * 턴 저장 중 삭제된 게임이나 구 브라우저 측 관리 잔재는 다른 경로로 지워지지 않는다.
 * 24시간 미만 기억은 보존한다 (저장 중인 턴의 기억 유실 방지).
 */
@Component
public class OrphanVectorSweeper {
    private static final Logger log = LoggerFactory.getLogger(OrphanVectorSweeper.class);
    static final Duration GRACE = Duration.ofHours(24);

    private final VectorService vectors;

    public OrphanVectorSweeper(VectorService vectors) { this.vectors = vectors; }

    /**
     * [1] 존재하지 않는 게임의 장기 기억 삭제 (기본 매일 04:30, app.vector-sweep-cron 으로 변경)
     *
     * <p>로그에는 삭제 건수만 남기고 본문은 남기지 않는다.
     *
     * @return 삭제 건수
     */
    @Scheduled(cron = "${app.vector-sweep-cron:0 30 4 * * *}")
    public int sweep() {
        int removed = vectors.purgeOrphans(System.currentTimeMillis() - GRACE.toMillis());
        if (removed > 0) log.info("Removed {} long-term memories of games that no longer exist", removed);   // 건수만 기록, 본문 금지
        return removed;
    }
}
