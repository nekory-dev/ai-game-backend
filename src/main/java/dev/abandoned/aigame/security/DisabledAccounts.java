package dev.abandoned.aigame.security;

import dev.abandoned.aigame.auth.repository.UserRepository;
import jakarta.annotation.PostConstruct;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 비활성화된 계정 id 의 메모리 집합. 요청마다 DB 를 조회하지 않고 이미 발급된 세션 쿠키를 바로 거부하기 위한 것이다.
 * 백엔드 인스턴스가 하나라는 전제에서 동작하며, 시작할 때 DB 에서 한 번 적재한다.
 */
@Component
public class DisabledAccounts {

    private final UserRepository users;
    private final Set<Long> ids = ConcurrentHashMap.newKeySet();

    public DisabledAccounts(UserRepository users) {
        this.users = users;
    }

    /** [1] 시작 시 비활성 계정 적재 */
    @PostConstruct
    void load() {
        ids.addAll(users.findDisabledIds());
    }

    /** [2] 비활성 계정인지 */
    public boolean contains(long userId) {
        return ids.contains(userId);
    }

    /** [3] 비활성 집합에 추가 */
    public void add(long userId) {
        ids.add(userId);
    }

    /** [4] 비활성 집합에서 제거 */
    public void remove(long userId) {
        ids.remove(userId);
    }
}
