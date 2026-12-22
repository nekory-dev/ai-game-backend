package dev.abandoned.aigame.gemini.template;

import java.util.Map;

/**
 * AI 게임 마스터 프롬프트 템플릿 저장소. 슬롯 표기는 {@code {{이름}}}.
 * 템플릿 원문은 TS 템플릿 리터럴 그대로이므로 수정 시 공백까지 유지할 것.
 */
public interface GeminiTemplates {

    /**
     * [1] 템플릿 원문 조회 (슬롯 치환 없음)
     *
     * @param name 템플릿 이름
     */
    String raw(String name);

    /**
     * [2] 슬롯 치환 후 완성 텍스트 반환
     *
     * 치환 값은 한 번만 반영하고 그 안의 슬롯 표기는 다시 해석하지 않는다.
     *
     * @param values 슬롯 이름별 값
     */
    String render(String name, Map<String, String> values);
}
