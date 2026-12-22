package dev.abandoned.aigame.game.js;

/** 원본 TypeScript 에서 JavaScript TypeError 가 발생했을 지점에 던지는 예외 (예: undefined 의 속성 접근). */
public class JsTypeError extends RuntimeException {
    public JsTypeError(String message) {
        super(message);
    }
}
