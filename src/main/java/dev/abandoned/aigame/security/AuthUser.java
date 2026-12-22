package dev.abandoned.aigame.security;

/** 인증된 사용자 (서버 세션이 가리키는 사용자 id 와 지금의 role). */
public record AuthUser(long id, String role) {

    /** 개발자 도구(토큰 사용량, 개발자 문구)를 쓸 수 있는 계정인지: 관리자 권한 */
    public boolean developer() {
        return "admin".equalsIgnoreCase(role);
    }
}
