package dev.abandoned.aigame.credit.controller;

import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.config.AppProperties;
import dev.abandoned.aigame.credit.service.CreditService;
import dev.abandoned.aigame.security.AuthUser;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 로그인한 계정의 크레딧 잔액, 내역, 무료 크레딧 수령 API (/api/credits). 응답은 캐시하지 않는다. */
@RestController
@RequestMapping("/api/credits")
public class CreditController {

    record Free(List<String> months, long credits, long monthlyCredits) {}

    record Entry(long deltaCredits, String type, String memo, long balanceAfter, long createdAt) {}

    record CreditView(boolean enabled, long balance, Free free, List<Entry> history) {}

    private final CreditService credits;
    private final AppProperties props;

    public CreditController(CreditService credits, AppProperties props) {
        this.credits = credits;
        this.props = props;
    }

    /** [1] GET /api/credits - 잔액, 수령 가능한 무료 크레딧, 최근 내역 */
    @GetMapping
    ResponseEntity<CreditView> get(@AuthenticationPrincipal AuthUser user, @RequestParam(name = "limit", defaultValue = "20") int limit) {
        var free = credits.freeStatus(user.id());
        var history = credits.history(user.id(), limit).stream()
                .map(e -> new Entry(e.getDeltaCredits(), e.getType().name(), e.getMemo(), e.getBalanceAfter(), e.getCreatedAt())).toList();
        return noStore(new CreditView(props.getCredit().isEnabled(), credits.balance(user.id()), new Free(free.months(), free.credits(), free.monthlyCredits()), history));
    }

    /** [2] POST /api/credits/free/claim - 수령 가능한 무료 크레딧을 모두 받는다 (받을 것이 없으면 granted 0) */
    @PostMapping("/free/claim")
    ResponseEntity<CreditService.FreeClaim> claim(@AuthenticationPrincipal AuthUser user) {
        if (!props.getCredit().isEnabled()) throw new ApiException(HttpStatus.NOT_FOUND, "Credits are disabled.");
        return noStore(credits.claimFree(user.id()));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().header("Cache-Control", "private, no-store").body(body);
    }
}
