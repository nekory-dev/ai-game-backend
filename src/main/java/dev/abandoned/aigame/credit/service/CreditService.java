package dev.abandoned.aigame.credit.service;

import dev.abandoned.aigame.auth.entity.User;
import dev.abandoned.aigame.auth.repository.UserRepository;
import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.config.AppProperties;
import dev.abandoned.aigame.credit.entity.CreditAccount;
import dev.abandoned.aigame.credit.entity.CreditLedgerEntry;
import dev.abandoned.aigame.credit.entity.LedgerType;
import dev.abandoned.aigame.credit.repository.CreditAccountRepository;
import dev.abandoned.aigame.credit.repository.CreditLedgerRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 크레딧 잔액과 원장. 모든 변경은 (type, refType, refId) 단위로 멱등이며 원장에는 행만 추가한다.
 * 금액은 크레딧 단위 정수 (1원 = app.credit.credits-per-krw 크레딧). refId 는 전체에서 유일해야 하므로 사용자별 참조는 id 에 사용자 번호를 포함한다.
 * 결제사는 이 서비스가 알지 못한다.
 */
@Service
public class CreditService {

    /** 이번 달 포함 수령 가능한 무료 크레딧 (months 는 수령 대상 연월 yyyy-MM). */
    public record FreeStatus(List<String> months, long credits, long monthlyCredits) {}

    /** 무료 크레딧 수령 결과 (granted 가 0 이면 받을 것이 없음). */
    public record FreeClaim(long granted, int months, long balance) {}

    static final ZoneId KST = ZoneId.of("Asia/Seoul");
    static final String INSUFFICIENT_MESSAGE = "크레딧이 부족합니다. 상점에서 충전하거나 무료 크레딧을 받아 주세요.";
    static final String CODE = "CREDIT_REQUIRED";
    static final String FREE_REF = "free";

    private final CreditAccountRepository accounts;
    private final CreditLedgerRepository ledger;
    private final UserRepository users;
    private final AppProperties props;
    private final Clock clock;

    @Autowired
    public CreditService(CreditAccountRepository accounts, CreditLedgerRepository ledger, UserRepository users, AppProperties props) {
        this(accounts, ledger, users, props, Clock.system(KST));
    }

    /** 테스트에서 시각을 고정하기 위한 생성자. */
    public CreditService(CreditAccountRepository accounts, CreditLedgerRepository ledger, UserRepository users, AppProperties props, Clock clock) {
        this.accounts = accounts;
        this.ledger = ledger;
        this.users = users;
        this.props = props;
        this.clock = clock;
    }

    /** [1] 현재 잔액 조회 (계정이 없으면 0) */
    @Transactional(readOnly = true)
    public long balance(long userId) {
        return accounts.findById(userId).map(CreditAccount::getBalanceCredits).orElse(0L);
    }

    /** [2] 새 호출을 허용할 잔액이 있는지 (잔액 > 0) */
    @Transactional(readOnly = true)
    public boolean hasSpendable(long userId) {
        return balance(userId) > 0;
    }

    /**
     * [3] 잔액 증가와 원장 추가
     *
     * @return 반영 후 잔액 (이미 반영된 참조면 변경 없이 현재 잔액)
     * @throws dev.abandoned.aigame.common.ApiException 금액이 0 이하이면 400
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public long credit(long userId, long amountCredits, LedgerType type, String refType, String refId, String memo) {
        requirePositive(amountCredits);
        return applyDelta(userId, amountCredits, type, refType, refId, memo, false);
    }

    /**
     * [4] 잔액 감소와 원장 추가 (잔액이 0 아래로 내려가는 차감은 거절)
     *
     * @return 반영 후 잔액 (이미 반영된 참조면 변경 없이 현재 잔액)
     * @throws dev.abandoned.aigame.common.ApiException 금액이 0 이하이면 400, 잔액이 모자라면 402 CREDIT_REQUIRED
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public long debit(long userId, long amountCredits, LedgerType type, String refType, String refId, String memo) {
        requirePositive(amountCredits);
        return applyDelta(userId, -amountCredits, type, refType, refId, memo, true);
    }

    /**
     * [5] 모델 호출 비용 차감 (이미 나간 비용이므로 잔액이 음수가 되어도 반영)
     *
     * 크레딧 = 올림(마이크로 USD / 1e6 x 환율 x 크레딧 환산 x 차감 배수), 비용이 있으면 최소 1. 같은 usageLogId 는 한 번만 차감.
     *
     * @return 반영 후 잔액
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public long debitForUsage(long userId, long usageLogId, long costMicroUsd) {
        if (costMicroUsd <= 0) return balance(userId);
        AppProperties.Credit cfg = props.getCredit();
        double credits = costMicroUsd / 1_000_000d * props.getBudget().getUsdKrwRate() * cfg.getCreditsPerKrw() * cfg.getUsageMarkup();
        long amount = Math.max(1, (long) Math.ceil(credits));
        return applyDelta(userId, -amount, LedgerType.USAGE, "usage", Long.toString(usageLogId), "", false);
    }

    /** [6] 원화 금액을 크레딧로 환산 */
    public long creditsOfKrw(long krw) {
        return krw * props.getCredit().getCreditsPerKrw();
    }

    /** [7] 최근 원장 최신순 조회 (limit 은 1~100 으로 보정) */
    @Transactional(readOnly = true)
    public List<CreditLedgerEntry> history(long userId, int limit) {
        int size = Math.max(1, Math.min(limit, 100));
        return ledger.findByUserIdOrderByIdDesc(userId, PageRequest.of(0, size));
    }

    /** [8] 수령 가능한 무료 크레딧 조회 (가입한 달부터 이번 달까지, 최대 보관 개월 수 한도, 이미 받은 달 제외) */
    @Transactional(readOnly = true)
    public FreeStatus freeStatus(long userId) {
        List<String> months = unclaimedMonths(userId);
        long monthly = props.getCredit().getMonthlyFreeCredits();
        return new FreeStatus(months, months.size() * monthly, monthly);
    }

    /**
     * [9] 수령 가능한 무료 크레딧을 모두 받는다 (달 단위로 멱등)
     *
     * 달마다 (BONUS, free, 사용자:연월) 로 멱등.
     * 계정 행을 먼저 잠근 뒤에 받은 달을 읽어야 동시 수령이 같은 달을 두 번 받지 않는다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public FreeClaim claimFree(long userId) {
        lockAccount(userId);
        List<String> months = unclaimedMonths(userId);
        long monthly = props.getCredit().getMonthlyFreeCredits();
        long balance = balance(userId);
        if (monthly <= 0) return new FreeClaim(0, 0, balance);
        int claimed = 0;
        for (String ym : months) {
            balance = applyDelta(userId, monthly, LedgerType.BONUS, FREE_REF, userId + ":" + ym, ym + " 무료 크레딧", false);
            claimed++;
        }
        return new FreeClaim(claimed * monthly, claimed, balance);
    }

    /**
     * [10] 계정 행 잠금 후 멱등 확인, 잔액 검사, 반영, 원장 추가
     * 멱등 확인은 잠금 뒤에 해야 하고, 변경 메서드는 REQUIRES_NEW 로 새 트랜잭션을 시작해 잠금 전에 읽은 스냅샷(REPEATABLE READ)이
     * 확인에 쓰이지 않게 한다 (호출자의 바깥 트랜잭션에서 먼저 읽었다면 동시에 커밋된 같은 참조를 놓쳐 유니크 제약 위반이 난다).
     *
     * @param nonNegative true 이면 결과 잔액이 0 미만이 되는 차감을 402 로 거절
     */
    private long applyDelta(long userId, long delta, LedgerType type, String refType, String refId, String memo, boolean nonNegative) {
        if (type == null || refType == null || refType.isBlank() || refId == null || refId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "원장 참조 정보가 필요합니다.");
        }
        CreditAccount account = lockAccount(userId);
        long now = clock.millis();

        if (ledger.existsByTypeAndRefTypeAndRefId(type, refType, refId)) {
            return account.getBalanceCredits();
        }
        long next = account.getBalanceCredits() + delta;
        if (nonNegative && next < 0) {
            throw new ApiException(HttpStatus.PAYMENT_REQUIRED, INSUFFICIENT_MESSAGE, CODE);
        }
        account.apply(delta, now);
        ledger.save(new CreditLedgerEntry(userId, delta, type, refType, refId, next, memo, now));
        return next;
    }

    /** [11] 계정 행 생성(없을 때)과 쓰기 잠금 */
    private CreditAccount lockAccount(long userId) {
        accounts.insertIfAbsent(userId, clock.millis());
        return accounts.lockByUserId(userId).orElseThrow();
    }

    /** [12] 받지 않은 무료 달 목록 (오래된 달부터) */
    private List<String> unclaimedMonths(long userId) {
        User user = users.findById(userId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Account not found."));
        YearMonth current = YearMonth.now(clock);
        YearMonth joined = YearMonth.from(Instant.ofEpochMilli(user.getCreatedAt()).atZone(KST));
        int keep = Math.max(1, props.getCredit().getFreeMaxAccumulatedMonths());
        YearMonth oldestKept = current.minusMonths(keep - 1L);
        YearMonth from = joined.isAfter(oldestKept) ? joined : oldestKept;
        List<String> months = new ArrayList<>();
        for (YearMonth m = from; !m.isAfter(current); m = m.plusMonths(1)) {
            String ym = m.toString();
            if (!ledger.existsByTypeAndRefTypeAndRefId(LedgerType.BONUS, FREE_REF, userId + ":" + ym)) months.add(ym);
        }
        return months;
    }

    private static void requirePositive(long amount) {
        if (amount <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "금액은 0보다 커야 합니다.");
        }
    }
}
