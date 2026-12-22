package dev.abandoned.aigame.userkey;

import java.util.function.Supplier;

/**
 * 현재 모델 호출이 이용자 키로 나가는지를 담는 호출 문맥 (ScopedValue). 평문 키는 이 범위 안에서만 존재한다.
 * 새 스레드로 넘어가면 문맥이 사라지므로 스레드를 넘기는 곳은 {@link #wrap(Runnable)} 로 현재 문맥을 잡아 다시 묶을 것.
 * 키 값은 로그와 예외 메시지에 절대 남기지 않는다.
 */
public final class CallerKey {
    private static final ScopedValue<String> OWN_KEY = ScopedValue.newInstance();

    private CallerKey() {}

    /** [1] 이용자 키 문맥인지 판정 */
    public static boolean isUser() {
        return OWN_KEY.isBound();
    }

    /** [2] 현재 문맥의 이용자 키 조회 (서비스 키 문맥이면 null) */
    public static String current() {
        return OWN_KEY.isBound() ? OWN_KEY.get() : null;
    }

    /**
     * [3] 이용자 키 문맥에서 작업 실행 (key 가 null 이면 문맥 없이 실행)
     *
     * @param key 이용자 평문 키
     */
    public static <T> T call(String key, Supplier<T> body) {
        if (key == null) return body.get();
        return ScopedValue.where(OWN_KEY, key).call(body::get);
    }

    /** [4] 이용자 키 문맥에서 작업 실행 (반환값 없음) */
    public static void run(String key, Runnable body) {
        if (key == null) {
            body.run();
            return;
        }
        ScopedValue.where(OWN_KEY, key).run(body);
    }

    /** [5] 현재 문맥을 잡아 다른 스레드에서도 같은 문맥으로 실행되게 감싸기 */
    public static Runnable wrap(Runnable task) {
        String key = current();
        return key == null ? task : () -> run(key, task);
    }

    /** [6] 현재 문맥을 잡아 다른 스레드에서도 같은 문맥으로 실행되게 감싸기 (반환값 있음) */
    public static <T> Supplier<T> wrap(Supplier<T> task) {
        String key = current();
        return key == null ? task : () -> call(key, task);
    }
}
