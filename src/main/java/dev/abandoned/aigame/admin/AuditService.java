package dev.abandoned.aigame.admin;

import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/** 관리자 행위 기록. 본문 열람처럼 "기록한 뒤에만 보여주는" 동작은 읽기 전에 {@link #record} 를 호출해야 한다. */
@Service
public class AuditService {

    private static final int DETAIL_MAX = 500;

    private final AuditLogRepository logs;

    public AuditService(AuditLogRepository logs) {
        this.logs = logs;
    }

    /**
     * [1] 감사 로그 한 건 기록 (즉시 저장)
     *
     * @param adminId 행위한 관리자 id (로그인 실패처럼 계정을 모르면 0)
     * @param detail 비밀과 본문을 넣지 말 것 (500자를 넘으면 잘림)
     */
    public void record(long adminId, String action, String targetType, String targetId, String detail, String ip) {
        String d = detail == null ? null : (detail.length() > DETAIL_MAX ? detail.substring(0, DETAIL_MAX) : detail);
        logs.saveAndFlush(new AuditLog(adminId, action, targetType, targetId, d, ip, System.currentTimeMillis()));
    }

    /** [2] 최신순 감사 로그 (1~200건) */
    public List<AuditLog> recent(int limit) {
        return logs.findAllByOrderByIdDesc(PageRequest.of(0, Math.max(1, Math.min(limit, 200))));
    }
}
