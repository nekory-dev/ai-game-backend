package dev.abandoned.aigame.admin;

import dev.abandoned.aigame.admin.AdminDtos.DayUsage;
import dev.abandoned.aigame.admin.AdminDtos.MessageRow;
import dev.abandoned.aigame.admin.AdminDtos.SessionRow;
import dev.abandoned.aigame.admin.AdminDtos.UserRow;
import dev.abandoned.aigame.budget.BudgetGuard;
import dev.abandoned.aigame.budget.Pricing;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 관리자 화면용 조회. **SELECT 만 실행한다** (쓰기는 정해진 서비스 메서드로만). 연결은 {@code adminReadJdbc} 이며 나중에
 * 읽기 전용 계정으로 교체할 수 있다. 비밀번호 해시와 코드 해시는 어떤 쿼리도 읽지 않는다.
 */
@Service
public class AdminQueryService {

    /** 한국 시간(+9h)의 날짜 번호를 만드는 식: 서버나 DB 의 시간대 설정과 무관하게 epoch ms 산술만 쓴다. */
    private static final String KST_DAY = "FLOOR((l.created_at + 32400000) / 86400000)";

    private final NamedParameterJdbcTemplate jdbc;
    private final BudgetGuard budget;
    private final Pricing pricing;

    public AdminQueryService(@Qualifier("adminReadJdbc") NamedParameterJdbcTemplate jdbc, BudgetGuard budget, Pricing pricing) {
        this.jdbc = jdbc;
        this.budget = budget;
        this.pricing = pricing;
    }

    /**
     * [1] 계정 목록 (최신 가입순)
     *
     * @param query 이메일 부분 일치 (빈 문자열이면 전체)
     * @param limit 최대 개수 (1~200)
     * @return 마지막 플레이 시각과 오늘, 이번 달 추정 비용(원)을 포함한 행
     */
    public List<UserRow> users(String query, int limit) {
        String q = query == null ? "" : query.trim();
        String like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        var params = new MapSqlParameterSource().addValue("q", q).addValue("like", like)
                .addValue("day", budget.startOfDay()).addValue("month", budget.startOfMonth()).addValue("limit", Math.max(1, Math.min(limit, 200)));
        return jdbc.query("""
                SELECT u.id, u.email, u.role, u.email_verified, u.disabled, u.created_at, p.nickname, p.tag,
                       EXISTS (SELECT 1 FROM invite_use iu WHERE iu.user_id = u.id) AS invited,
                       (SELECT MAX(s.updated_at) FROM game_session s WHERE s.user_id = u.id AND s.slot IS NULL) AS last_played,
                       COALESCE((SELECT SUM(l.cost_micro_usd) FROM usage_log l WHERE l.user_id = u.id AND l.created_at >= :day), 0) AS day_micro,
                       COALESCE((SELECT SUM(l.cost_micro_usd) FROM usage_log l WHERE l.user_id = u.id AND l.created_at >= :month), 0) AS month_micro
                FROM users u LEFT JOIN user_profile p ON p.user_id = u.id
                WHERE (:q = '' OR u.email LIKE :like)
                ORDER BY u.id DESC LIMIT :limit
                """, params, (rs, i) -> new UserRow(rs.getLong("id"), rs.getString("email"), rs.getString("role"), rs.getBoolean("email_verified"),
                rs.getBoolean("disabled"), rs.getBoolean("invited"), rs.getLong("created_at"), rs.getObject("last_played") == null ? null : rs.getLong("last_played"),
                pricing.microUsdToKrw(rs.getLong("day_micro")), pricing.microUsdToKrw(rs.getLong("month_micro")), rs.getString("nickname"), rs.getString("tag")));
    }

    /**
     * [2] 일별 사용량 (한국 시간 날짜, 일반 사용자와 관리자 분리)
     *
     * @param days 최근 며칠 (1~90)
     */
    public List<DayUsage> usageByDay(int days) {
        int d = Math.max(1, Math.min(days, 90));
        long from = (LocalDate.now(java.time.ZoneId.of("Asia/Seoul")).minusDays(d - 1L).toEpochDay() * 86_400_000L) - 32_400_000L;
        return jdbc.query("SELECT " + KST_DAY + " AS day_no, "
                + "SUM(CASE WHEN LOWER(COALESCE(u.role, 'player')) = 'admin' THEN 0 ELSE l.cost_micro_usd END) AS players_micro, "
                + "SUM(CASE WHEN LOWER(COALESCE(u.role, 'player')) = 'admin' THEN l.cost_micro_usd ELSE 0 END) AS admin_micro, COUNT(*) AS calls "
                + "FROM usage_log l LEFT JOIN users u ON u.id = l.user_id WHERE l.created_at >= :from GROUP BY day_no ORDER BY day_no DESC",
                Map.of("from", from), (rs, i) -> new DayUsage(LocalDate.ofEpochDay(rs.getLong("day_no")).toString(),
                        pricing.microUsdToKrw(rs.getLong("players_micro")), pricing.microUsdToKrw(rs.getLong("admin_micro")), rs.getLong("calls")));
    }

    /** [3] 이번 달 일반 사용자 비용 합계 (원) */
    public long monthPlayersKrw() {
        Long micro = jdbc.queryForObject("SELECT COALESCE(SUM(l.cost_micro_usd), 0) FROM usage_log l LEFT JOIN users u ON u.id = l.user_id "
                + "WHERE l.created_at >= :month AND LOWER(COALESCE(u.role, 'player')) <> 'admin'", Map.of("month", budget.startOfMonth()), Long.class);
        return pricing.microUsdToKrw(micro == null ? 0 : micro);
    }

    /** [4] 사용자의 게임 목록 (최근 갱신순, 진행 중 게임과 저장 슬롯 포함) */
    public List<SessionRow> sessionsOf(long userId) {
        return jdbc.query("SELECT id, slot, turn_no, updated_at FROM game_session WHERE user_id = :uid ORDER BY updated_at DESC LIMIT 50",
                Map.of("uid", userId), (rs, i) -> new SessionRow(rs.getString("id"), rs.getObject("slot") == null ? null : rs.getInt("slot"),
                        rs.getInt("turn_no"), rs.getLong("updated_at")));
    }

    /** [5] 세션이 그 사용자의 것인지 */
    public boolean ownsSession(long userId, String sessionId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM game_session WHERE id = :sid AND user_id = :uid",
                Map.of("sid", sessionId, "uid", userId), Integer.class);
        return n != null && n > 0;
    }

    /**
     * [6] 세션의 대화 원문 (가려지기 전 실제 텍스트)
     *
     * 호출 전에 반드시 감사 로그를 남길 것.
     *
     * @param limit 최대 개수 (1~500)
     */
    public List<MessageRow> messages(String sessionId, int limit) {
        return jdbc.query("SELECT seq, role, content, created_at FROM game_message WHERE session_id = :sid ORDER BY seq LIMIT :limit",
                Map.of("sid", sessionId, "limit", Math.max(1, Math.min(limit, 500))),
                (rs, i) -> new MessageRow(rs.getInt("seq"), rs.getString("role"), rs.getString("content"), rs.getLong("created_at")));
    }
}
