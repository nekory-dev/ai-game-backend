package dev.abandoned.aigame.userkey;

import org.springframework.data.jpa.repository.JpaRepository;

/** 이용자 API 키 암호문 저장소. */
public interface UserApiKeyRepository extends JpaRepository<UserApiKey, Long> {
}
