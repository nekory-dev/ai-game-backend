package dev.abandoned.aigame.gemini.service;

import dev.abandoned.aigame.gemini.exception.GeminiApiException;
import dev.abandoned.aigame.userkey.CallerKey;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** 가상 스레드로 호출해 타임아웃을 걸고, 일시 오류는 지수 백오프로 재시도하는 실행기. */
@Service
public class RetryingGeminiCallExecutor implements GeminiCallExecutor {
    private static final Logger log = LoggerFactory.getLogger(RetryingGeminiCallExecutor.class);
    private static final ExecutorService CALLS = Executors.newVirtualThreadPerTaskExecutor();

    private final RetryPolicy retryPolicy;

    @Autowired
    public RetryingGeminiCallExecutor() { this(RetryPolicy.standard()); }

    public RetryingGeminiCallExecutor(RetryPolicy retryPolicy) { this.retryPolicy = retryPolicy; }

    /** [1] 호출 실행 (재시도 최대 2회, 대기는 정책의 초기 지연부터 두 배씩 증가) */
    @Override
    public <T> T execute(Supplier<T> call) { return withRetry(call, 2, retryPolicy.initialDelayMs()); }

    /**
     * [2] 일시 오류 재시도 처리
     *
     * 상태 429/500/503/504 또는 과부하/한도/타임아웃 문구가 있으면 재시도 대상. 대기 중 인터럽트되면 원래 예외를 던진다.
     *
     * @param retries 남은 재시도 횟수
     * @param delay 다음 대기 시간(ms)
     */
    private <T> T withRetry(Supplier<T> fn, int retries, long delay) {
        try {
            return withTimeout(fn);
        } catch (RuntimeException error) {
            int status = error instanceof GeminiApiException g ? g.status() : 0;
            String msg = error.getMessage();
            boolean retryable = status == 429 || status == 500 || status == 503 || status == 504
                    || (msg != null && (msg.contains("high demand") || msg.contains("rate limit") || msg.contains("503")
                    || msg.contains("504") || msg.contains("UNAVAILABLE") || msg.contains("Timeout") || msg.contains("Deadline")));
            if (retries > 0 && retryable) {
                log.warn("Model busy or internal error (Status: {}), retrying in {}ms... ({} left)", status, delay, retries);
                try { Thread.sleep(delay); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); throw error; }
                return withRetry(fn, retries - 1, delay * 2);
            }
            throw error;
        }
    }

    /**
     * [3] 타임아웃 적용 실행
     *
     * 시간 초과 시 작업을 취소하고 "API Timeout" 예외를 던진다 (GeminiFailure 가 이 메시지로 타임아웃을 판별).
     */
    private <T> T withTimeout(Supplier<T> fn) {
        Future<T> future = CALLS.submit(CallerKey.wrap(fn)::get);   // 새 가상 스레드로 넘어가도 이용자 키 문맥 유지
        try {
            return future.get(retryPolicy.timeoutMs(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new RuntimeException("API Timeout");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException re) throw re;
            throw new RuntimeException(e.getCause());
        }
    }
}
