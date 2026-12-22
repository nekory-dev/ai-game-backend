package dev.abandoned.aigame.legal.service;

import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.config.AppProperties;
import dev.abandoned.aigame.legal.entity.TermsAgreement;
import dev.abandoned.aigame.legal.repository.TermsAgreementRepository;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** 약관 본문(legal/terms.md)과 버전, 가입 때 동의 확인과 기록. 본문과 버전은 서버가 가지고 있고 화면은 받아서 보여주기만 한다. */
@Service
public class TermsService {

    public static final String REQUIRED_CODE = "TERMS_REQUIRED";

    /** 약관 한 벌 (title 은 본문 첫 줄의 제목). */
    public record Terms(String version, String title, String body, boolean required) {}

    private final AppProperties.Terms cfg;
    private final TermsAgreementRepository agreements;
    private final String title;
    private final String body;

    public TermsService(AppProperties props, TermsAgreementRepository agreements) {
        this.cfg = props.getTerms();
        this.agreements = agreements;
        String text;
        try {
            text = new String(new ClassPathResource("legal/terms.md").getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new UncheckedIOException("약관 파일을 읽지 못했습니다.", e);
        }
        int newline = text.indexOf('\n');
        String first = newline < 0 ? text : text.substring(0, newline);
        this.title = first.replaceFirst("^#+\\s*", "").strip();
        this.body = newline < 0 ? "" : text.substring(newline + 1).strip();
    }

    /** [1] 현재 약관 */
    public Terms current() {
        return new Terms(cfg.getVersion(), title, body, cfg.isRequired());
    }

    /**
     * [2] 가입 요청의 약관 동의 확인 (설정이 꺼져 있으면 통과)
     *
     * @throws ApiException 400 TERMS_REQUIRED: 현재 버전이 아닌 값을 보냈거나 동의하지 않았을 때
     */
    public void assertAccepted(String version) {
        if (cfg.isRequired() && !cfg.getVersion().equals(version)) {
            throw ApiException.of(HttpStatus.BAD_REQUEST, "error.terms_required", REQUIRED_CODE);
        }
    }

    /** [3] 동의 기록 저장 (동의한 버전이 있을 때만) */
    public void record(long userId, String version) {
        if (version != null && !version.isBlank()) agreements.save(new TermsAgreement(userId, version, System.currentTimeMillis()));
    }
}
