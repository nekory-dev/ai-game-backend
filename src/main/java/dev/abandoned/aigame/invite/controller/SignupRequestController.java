package dev.abandoned.aigame.invite.controller;

import dev.abandoned.aigame.auth.dto.SignupRequestBody;
import dev.abandoned.aigame.invite.service.InviteService;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 가입 신청 API (/api/auth/signup-request). 인증 없이 열려 있으며 기존 /api/auth 요청 제한을 그대로 받는다. */
@RestController
@RequestMapping("/api/auth")
public class SignupRequestController {

    private final InviteService invites;

    public SignupRequestController(InviteService invites) {
        this.invites = invites;
    }

    /**
     * [1] POST /api/auth/signup-request - 가입 신청
     *
     * 이미 가입했거나 이미 신청한 이메일이어도 항상 {"ok": true} 를 돌려준다 (가입 여부와 신청 상태 노출 방지).
     */
    @PostMapping("/signup-request")
    ResponseEntity<Map<String, Boolean>> request(@Valid @RequestBody SignupRequestBody body) {
        invites.request(body.email(), body.note());
        return ResponseEntity.ok(Map.of("ok", true));
    }
}
