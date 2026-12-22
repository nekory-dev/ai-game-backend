package dev.abandoned.aigame.admin;

import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/** 감사 로그 리포지토리. */
public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    /** [1] 최신순 목록 (개수는 Pageable 로 제한) */
    List<AuditLog> findAllByOrderByIdDesc(Pageable page);
}
