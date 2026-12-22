package dev.abandoned.aigame.saves.controller;

import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.saves.dto.SaveRequest;
import dev.abandoned.aigame.saves.dto.SaveResponse;
import dev.abandoned.aigame.saves.service.SaveService;
import dev.abandoned.aigame.security.AuthUser;
import java.math.BigDecimal;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 저장 슬롯 API (/api/saves). 로그인 사용자 본인의 슬롯만 접근. */
@RestController
@RequestMapping("/api/saves")
public class SavesController {

    private final SaveService saves;

    public SavesController(SaveService saves) {
        this.saves = saves;
    }

    /**
     * [1] GET /api/saves - 내 저장 슬롯 목록 조회
     *
     * @return {"saves": [...]}
     */
    @GetMapping
    SaveResponse.Listing list(@AuthenticationPrincipal AuthUser user) {
        return new SaveResponse.Listing(saves.list(user.id()));
    }

    /**
     * [2] PUT /api/saves/{slot} - 슬롯 저장 (없으면 생성, 있으면 덮어쓰기)
     *
     * @param slot 슬롯 번호 (-1 ~ 99 정수)
     * @return {"ok": true}
     * @throws ApiException 400 슬롯 번호 또는 본문 검증 실패 시 발생
     */
    @PutMapping("/{slot}")
    Map<String, Boolean> put(@AuthenticationPrincipal AuthUser user, @PathVariable String slot,
                             @RequestBody SaveRequest body) {
        String data = body.text();
        saves.put(user.id(), parseSlot(slot), data);
        return Map.of("ok", true);
    }

    /**
     * [3] DELETE /api/saves/{slot} - 슬롯 삭제
     *
     * @param slot 슬롯 번호 (-1 ~ 99 정수)
     * @return {"ok": true}
     */
    @DeleteMapping("/{slot}")
    Map<String, Boolean> delete(@AuthenticationPrincipal AuthUser user, @PathVariable String slot) {
        saves.delete(user.id(), parseSlot(slot));
        return Map.of("ok", true);
    }

    /**
     * [4] 슬롯 번호 파싱 (zod 의 z.coerce.number().int().min(-1).max(99) 와 동일 규칙)
     *
     * @param raw 경로 변수 문자열 (앞뒤 공백 허용, 소수부가 0 인 값 허용)
     * @return -1 이상 99 이하 정수
     * @throws ApiException 400 "Invalid slot." 숫자 아님, 정수 아님, 범위 밖일 때 발생
     */
    static int parseSlot(String raw) {
        try {
            BigDecimal n = new BigDecimal(raw.trim());
            if (n.stripTrailingZeros().scale() <= 0 && n.compareTo(BigDecimal.valueOf(-1)) >= 0
                    && n.compareTo(BigDecimal.valueOf(99)) <= 0) {
                return n.intValueExact();
            }
        } catch (NumberFormatException | ArithmeticException ignored) {
            // 아래 400 으로 처리
        }
        throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid slot.");
    }
}
