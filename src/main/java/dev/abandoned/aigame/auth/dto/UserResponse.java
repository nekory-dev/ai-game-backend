package dev.abandoned.aigame.auth.dto;

/** 클라이언트에 노출하는 사용자 정보 {"user": {id, email, role, nickname, tag}, "needsInvite": boolean}. needsInvite 가 true 이면 초대 코드를 입력하기 전에는 게임을 쓸 수 없다. */
public record UserResponse(User user, boolean needsInvite) {

    /** 노출 필드: id, email, role, 닉네임, 식별 번호 (비밀번호 해시와 생년월일 등은 제외). */
    public record User(long id, String email, String role, String nickname, String tag) {}

    /** [1] 엔티티, 초대 코드 입력 필요 여부, 표시 이름으로 응답 생성 */
    public static UserResponse of(dev.abandoned.aigame.auth.entity.User u, boolean needsInvite, dev.abandoned.aigame.profile.service.ProfileService.Display display) {
        return new UserResponse(new User(u.getId(), u.getEmail(), u.getRole(), display.nickname(), display.tag()), needsInvite);
    }
}
