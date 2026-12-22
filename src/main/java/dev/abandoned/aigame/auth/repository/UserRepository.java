package dev.abandoned.aigame.auth.repository;

import dev.abandoned.aigame.auth.entity.User;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** 사용자 저장소. */
public interface UserRepository extends JpaRepository<User, Long> {

    /** [1] 이메일로 사용자 조회 (대소문자 무시: email 컬럼이 대소문자 비구분 collation 이고 유니크 인덱스가 걸려 있음) */
    Optional<User> findByEmail(String email);

    /** [2] 비활성화된 계정의 id 목록 (서버 시작 시 메모리 집합 적재용) */
    @Query("select u.id from User u where u.disabled = true")
    List<Long> findDisabledIds();
}
