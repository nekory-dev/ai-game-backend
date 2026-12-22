package dev.abandoned.aigame.legal.repository;

import dev.abandoned.aigame.legal.entity.TermsAgreement;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TermsAgreementRepository extends JpaRepository<TermsAgreement, Long> {

    /** [1] 사용자의 동의 기록 */
    List<TermsAgreement> findByUserIdOrderByIdAsc(long userId);
}
