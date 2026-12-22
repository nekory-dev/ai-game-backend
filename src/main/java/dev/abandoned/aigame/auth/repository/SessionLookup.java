package dev.abandoned.aigame.auth.repository;

/** 세션과 계정을 한 번에 조회한 결과 (요청마다 쓰는 인증용). */
public record SessionLookup(long userId, String role, boolean disabled, long createdAt, long lastSeenAt, long expiresAt) {}
