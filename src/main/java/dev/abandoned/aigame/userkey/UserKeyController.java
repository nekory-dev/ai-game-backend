package dev.abandoned.aigame.userkey;

import dev.abandoned.aigame.security.AuthUser;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 이용자 API 키 등록, 상태, 삭제 API (/api/credits/api-key). 응답은 캐시하지 않고 키 값은 어떤 응답에도 싣지 않는다. */
@RestController
@RequestMapping("/api/credits/api-key")
public class UserKeyController {

    /** 등록 요청. toString 은 키 값을 가린다 (요청 로그에 키가 남지 않게). */
    public record RegisterRequest(String apiKey, String termsVersion) {
        @Override public String toString() { return "RegisterRequest[apiKey=***, termsVersion=" + termsVersion + "]"; }
    }

    private final UserKeyService keys;

    public UserKeyController(UserKeyService keys) {
        this.keys = keys;
    }

    /** [1] GET /api/credits/api-key - 등록 여부와 끝 4자리 */
    @GetMapping
    ResponseEntity<UserKeyService.Status> status(@AuthenticationPrincipal AuthUser user) {
        return noStore(keys.status(user.id()));
    }

    /** [2] PUT /api/credits/api-key - 키 등록 (구글 호출로 검증 후 암호화 저장, 같은 사용자는 교체) */
    @PutMapping
    ResponseEntity<UserKeyService.Status> register(@AuthenticationPrincipal AuthUser user, @RequestBody RegisterRequest body) {
        return noStore(keys.register(user.id(), body.apiKey(), body.termsVersion()));
    }

    /** [3] DELETE /api/credits/api-key - 키 삭제 */
    @DeleteMapping
    ResponseEntity<UserKeyService.Status> delete(@AuthenticationPrincipal AuthUser user) {
        keys.delete(user.id());
        return noStore(keys.status(user.id()));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().header("Cache-Control", "private, no-store").body(body);
    }
}
