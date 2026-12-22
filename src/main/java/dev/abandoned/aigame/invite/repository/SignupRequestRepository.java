package dev.abandoned.aigame.invite.repository;

import dev.abandoned.aigame.invite.entity.SignupRequest;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** 가입 신청 리포지토리. */
public interface SignupRequestRepository extends JpaRepository<SignupRequest, Long> {

    /** [1] 이메일로 조회 (이메일당 신청은 하나, 비교는 DB 의 대소문자 무시 collation) */
    Optional<SignupRequest> findByEmail(String email);

    /** [2] 상태별 목록 (오래된 신청이 먼저) */
    List<SignupRequest> findByStatusOrderByCreatedAtAsc(String status);
}
