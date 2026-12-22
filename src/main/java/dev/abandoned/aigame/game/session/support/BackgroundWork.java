package dev.abandoned.aigame.game.session.support;

import dev.abandoned.aigame.budget.UsageRecorder;
import dev.abandoned.aigame.userkey.CallerKey;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 플레이어 응답을 지연시키면 안 되는 후처리 실행. 대상은 턴의 장기 기억 저장과 오래된 로그 압축.
 * 실패는 로그만 남기고 무시 (브라우저의 fire-and-forget 호출과 동일).
 */
@Component
public class BackgroundWork {
    private static final Logger log = LoggerFactory.getLogger(BackgroundWork.class);

    private final Executor executor = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * [1] 백그라운드 작업 비동기 실행 (가상 스레드)
     *
     * RuntimeException 은 경고 로그만 남기고 삼킬 것.
     *
     * @param what 로그에 남길 작업 이름
     * @param task 실행할 작업
     */
    public void run(String what, Runnable task) {
        Runnable bound = CallerKey.wrap(task);   // 새 가상 스레드로 넘어가도 이용자 키 문맥 유지
        boolean free = UsageRecorder.isFree();   // 무료 턴의 후처리 비용도 차감하지 않음
        executor.execute(() -> {
            try {
                if (free) UsageRecorder.withoutCharge(() -> { bound.run(); return null; });
                else bound.run();
            } catch (RuntimeException e) {
                log.warn("Background task '{}' failed: {}", what, e.getMessage());
            }
        });
    }
}
