package dev.abandoned.aigame.legal.controller;

import dev.abandoned.aigame.legal.service.TermsService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 약관 조회 API (/api/legal/terms). 로그인 전(가입 화면)에도 쓰이므로 인증 없이 열려 있다. */
@RestController
@RequestMapping("/api/legal")
public class TermsController {

    private final TermsService terms;

    public TermsController(TermsService terms) {
        this.terms = terms;
    }

    /** [1] GET /api/legal/terms - 현재 약관 (version, title, body, required) */
    @GetMapping("/terms")
    ResponseEntity<TermsService.Terms> terms() {
        return ResponseEntity.ok().header("Cache-Control", "no-cache").body(terms.current());
    }
}
