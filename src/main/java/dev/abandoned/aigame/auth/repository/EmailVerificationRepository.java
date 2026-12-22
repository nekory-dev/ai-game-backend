package dev.abandoned.aigame.auth.repository;

import dev.abandoned.aigame.auth.entity.EmailVerification;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** 이메일 인증 대기 토큰 저장소. */
public interface EmailVerificationRepository extends JpaRepository<EmailVerification, String> {

    /** [1] 사용자의 인증 토큰 전체 삭제 */
    void deleteByUserId(Long userId);

    /** [2] 사용자의 가장 최근 인증 토큰 조회 */
    Optional<EmailVerification> findFirstByUserIdOrderByCreatedAtDesc(Long userId);
}
