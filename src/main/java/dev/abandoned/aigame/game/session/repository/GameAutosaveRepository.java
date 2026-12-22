package dev.abandoned.aigame.game.session.repository;

import dev.abandoned.aigame.game.session.entity.GameAutosave;
import org.springframework.data.jpa.repository.JpaRepository;

/** 자동저장 조회/저장 리포지토리 (키: 세션 id). */
public interface GameAutosaveRepository extends JpaRepository<GameAutosave, String> {}
