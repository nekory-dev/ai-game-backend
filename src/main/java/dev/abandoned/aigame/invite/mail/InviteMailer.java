package dev.abandoned.aigame.invite.mail;

/** 초대 코드 메일 발송 계약. 승인 직후 호출되므로 인증 메일과 달리 동기 실행하고 실패를 예외로 알린다. */
public interface InviteMailer {

    /**
     * [1] 초대 코드 메일 발송
     *
     * @param code 사용자에게 보여줄 형식의 코드 원문 (서버에는 해시만 남는 값이므로 로그에 남기지 말 것, 개발용 구현 제외)
     * @param expiresAtMs 코드 만료 시각 (epoch ms)
     * @throws RuntimeException 발송에 실패하면 던진다 (호출 측이 승인을 되돌린다)
     */
    void send(String toEmail, String code, long expiresAtMs);
}
