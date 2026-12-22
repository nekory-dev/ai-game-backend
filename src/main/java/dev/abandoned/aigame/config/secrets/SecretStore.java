package dev.abandoned.aigame.config.secrets;

import java.util.Optional;

/** 시크릿 저장소 읽기 계약 (운영은 Google Secret Manager). 값은 로그에 남기지 않을 것. */
public interface SecretStore {

    /**
     * [1] 시크릿 현재 값 조회
     *
     * @return 앞뒤 공백 제거된 값, 시크릿이 없으면 빈 Optional
     */
    Optional<String> read(String secretId);
}
