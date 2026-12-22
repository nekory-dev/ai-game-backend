package dev.abandoned.aigame.auth.mail;

/** 가입 또는 재발송 트랜잭션 안에서 발행하는 이벤트. 메일은 커밋 이후에만 발송. */
public record VerificationRequested(String email, String token) {}
