package dev.abandoned.aigame.common;

import java.io.IOException;

/** 요청 본문이 BodySizeLimitFilter.LIMIT 초과 시 본문 읽기 단계에서 던지는 예외. 413 으로 변환. */
public class PayloadTooLargeException extends IOException {
    public PayloadTooLargeException() {
        super("Payload too large.");
    }
}
