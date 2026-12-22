package dev.abandoned.aigame.invite.repository;

import dev.abandoned.aigame.invite.entity.InviteUse;
import org.springframework.data.jpa.repository.JpaRepository;

/** 초대 코드 사용 기록 리포지토리. */
public interface InviteUseRepository extends JpaRepository<InviteUse, Long> {}
