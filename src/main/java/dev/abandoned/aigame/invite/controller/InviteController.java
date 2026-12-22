package dev.abandoned.aigame.invite.controller;

import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.invite.service.InviteService;
import dev.abandoned.aigame.security.AuthUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 로그인한 계정의 초대 코드 API (/api/auth). 코드 입력 화면이 사용하며 요청 제한은 /api/auth 의 것을 그대로 받는다. */
@RestController
@RequestMapping("/api/auth")
public class InviteController {

    private final InviteService invites;
    private final UserRepository users;

    public InviteController(InviteService invites, UserRepository users) {
        this.invites = invites;
        this.users = users;
    }

    /** 코드 입력 요청 본문. */
    record CodeBody(@NotNull(message = "Required") @Size(min = 1, max = 64, message = "Expected 1-64 characters") String code) {}

    /** 코드 요청 본문 (메모는 선택). */
    record NoteBody(@Size(max = 200, message = "Too big: expected string to have <=200 characters") String note) {}

    /**
     * [1] POST /api/auth/redeem-invite - 초대 코드 입력
     *
     * 성공하면 이 계정은 서비스를 쓸 수 있다. 오류는 이유를 구분하지 않는 403 (INVITE_INVALID).
     */
    @PostMapping("/redeem-invite")
    ResponseEntity<Map<String, Boolean>> redeem(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody CodeBody body) {
        invites.redeem(body.code(), user.id());
        return ResponseEntity.ok(Map.of("ok", true));
    }

    /**
     * [2] POST /api/auth/invite-request - 관리자에게 초대 코드 요청
     *
     * 이 계정의 이메일로 신청을 접수한다. 관리자가 승인하면 그 이메일로 코드가 발송된다.
     */
    @PostMapping("/invite-request")
    ResponseEntity<Map<String, Boolean>> requestCode(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody(required = false) NoteBody body) {
        String email = users.findById(user.id()).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Account no longer exists.")).getEmail();
        invites.requestFromAccount(email, body == null ? "" : body.note());
        return ResponseEntity.ok(Map.of("ok", true));
    }
}
