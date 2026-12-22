package dev.abandoned.aigame.ui;

import java.util.concurrent.TimeUnit;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 화면 글자 API (/api/ui). 로그인 전 화면(로그인, 가입)도 글자가 필요하므로 인증 없이 열려 있고, 관리자와 조건부 문구는 이 응답에 들어가지 않는다.
 * 내용 해시(version)를 ETag 로 쓰므로 바뀌지 않았으면 304 로 응답한다.
 */
@RestController
@RequestMapping("/api/ui")
public class UiTextController {

    private final UiTextService texts;

    public UiTextController(UiTextService texts) {
        this.texts = texts;
    }

    /**
     * [1] GET /api/ui/strings - 공개 문구 번들 {lang, version, strings}
     *
     * 언어는 lang 파라미터, 없으면 Accept-Language 의 첫 언어, 지원하지 않으면 기본 언어.
     */
    @GetMapping("/strings")
    ResponseEntity<UiTextService.Bundle> strings(@RequestParam(name = "lang", required = false) String lang,
                                                 @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage,
                                                 @RequestHeader(name = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        String requested = lang != null ? lang : firstLanguage(acceptLanguage);
        UiTextService.Bundle bundle = texts.publicBundle(requested);
        String etag = "\"" + bundle.lang() + "-" + bundle.version() + "\"";
        var headers = ResponseEntity.ok().eTag(etag).cacheControl(CacheControl.noCache()).header(HttpHeaders.VARY, HttpHeaders.ACCEPT_LANGUAGE);
        if (etag.equals(ifNoneMatch)) return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).cacheControl(CacheControl.maxAge(0, TimeUnit.SECONDS).cachePublic().mustRevalidate()).build();
        return headers.body(bundle);
    }

    /** 선택 버튼용 언어 항목 (코드와 그 언어 자신의 이름). */
    record LanguageOption(String code, String name) {}

    /**
     * [2] GET /api/ui/languages - 지원 언어 목록 (기본 언어가 먼저, 나머지는 코드순)
     */
    @GetMapping("/languages")
    ResponseEntity<java.util.List<LanguageOption>> languages() {
        String base = texts.defaultLang();
        var codes = new java.util.ArrayList<>(new java.util.TreeSet<>(texts.languages()));
        codes.remove(base);
        codes.add(0, base);
        var out = codes.stream().map(c -> new LanguageOption(c, texts.languageName(c))).toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(out);
    }

    private static String firstLanguage(String acceptLanguage) {
        if (acceptLanguage == null || acceptLanguage.isBlank()) return null;
        String first = acceptLanguage.split(",")[0].trim();
        int semicolon = first.indexOf(';');
        return semicolon > 0 ? first.substring(0, semicolon) : first;
    }
}
