package dev.abandoned.aigame.admin;

import dev.abandoned.aigame.auth.entity.User;
import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.security.DisabledAccounts;
import dev.abandoned.aigame.security.SessionService;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 관리자 로그인 검증과 계정 비활성화. 쓰기는 이 서비스의 메서드로만 이루어진다. */
@Service
public class AdminAccountService {

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final DisabledAccounts disabled;
    private final SessionService sessions;
    /** 이메일이 없을 때도 비교를 수행해 응답 시간으로 계정 존재를 알 수 없게 하는 더미 해시. */
    private final String dummyHash;

    public AdminAccountService(UserRepository users, PasswordEncoder encoder, DisabledAccounts disabled, SessionService sessions) {
        this.sessions = sessions;
        this.users = users;
        this.encoder = encoder;
        this.disabled = disabled;
        this.dummyHash = encoder.encode("dummy-password-for-timing");
    }

    /**
     * [1] 관리자 로그인 검증
     *
     * 비밀번호, 관리자 역할, 이메일 인증, 활성 상태를 모두 만족해야 하며 어느 하나라도 틀리면 같은 401 응답이다.
     *
     * @return 로그인한 관리자 계정
     * @throws ApiException 401 하나라도 만족하지 못할 때
     */
    @Transactional(readOnly = true)
    public User login(String email, String password) {
        var found = users.findByEmail(email);
        boolean matches = encoder.matches(password, found.map(User::getPasswordHash).orElse(dummyHash));
        boolean allowed = matches && found.filter(User::isEmailVerified).filter(u -> !u.isDisabled())
                .filter(u -> "admin".equalsIgnoreCase(u.getRole())).isPresent();
        if (!allowed) throw new ApiException(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호가 올바르지 않습니다.");
        return found.get();
    }

    /**
     * [2] 계정 비활성화 또는 복구
     *
     * 관리자 계정은 비활성화할 수 없다 (본인을 잠그는 사고 방지). 비활성화하면 이미 발급된 세션을 모두 삭제해 쿠키가 바로 거부되고, 복구해도 다시 로그인해야 한다.
     *
     * @throws ApiException 404 계정 없음, 409 관리자 계정을 비활성화하려 할 때
     */
    @Transactional
    public User setDisabled(long userId, boolean value) {
        User user = users.findById(userId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "계정을 찾을 수 없습니다."));
        if (value && "admin".equalsIgnoreCase(user.getRole())) throw new ApiException(HttpStatus.CONFLICT, "관리자 계정은 비활성화할 수 없습니다.");
        user.setDisabled(value);
        if (value) {
            disabled.add(userId);
            sessions.revokeAll(userId);   // 이미 발급된 세션을 모두 삭제 (복구 후에는 다시 로그인)
        } else {
            disabled.remove(userId);
        }
        return user;
    }
}
