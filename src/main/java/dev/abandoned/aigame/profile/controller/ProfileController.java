package dev.abandoned.aigame.profile.controller;

import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.profile.service.ProfileService;
import dev.abandoned.aigame.security.AuthUser;
import dev.abandoned.aigame.ui.UiTextService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 로그인한 계정의 프로필 API (/api/auth/profile). 생년월일은 이 응답에서만 내려가고 캐시하지 않는다. */
@RestController
@RequestMapping("/api/auth/profile")
public class ProfileController {

    /** 저장 요청. birthDate 는 yyyy-MM-dd, null 이면 삭제. */
    record ProfileBody(@NotNull(message = "Required") @Size(max = 64, message = "Too big: expected string to have <=64 characters") String nickname,
                       LocalDate birthDate) {}

    /** 언어 저장 요청. language 는 서버가 지원하는 언어 코드. */
    record LanguageBody(@NotNull(message = "Required") String language) {}

    private final ProfileService profiles;
    private final UiTextService texts;

    public ProfileController(ProfileService profiles, UiTextService texts) {
        this.profiles = profiles;
        this.texts = texts;
    }

    /** [1] GET /api/auth/profile - 닉네임, 식별 번호, 생년월일 */
    @GetMapping
    ResponseEntity<ProfileService.ProfileView> get(@AuthenticationPrincipal AuthUser user) {
        return noStore(profiles.view(user.id()));
    }

    /** [2] PUT /api/auth/profile - 닉네임과 생년월일 저장 (2111, 2112년은 이스터에그 대사로 400 BIRTH_EASTER_EGG) */
    @PutMapping
    ResponseEntity<ProfileService.ProfileView> put(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody ProfileBody body) {
        return noStore(profiles.update(user.id(), body.nickname(), body.birthDate()));
    }

    /**
     * [3] PUT /api/auth/profile/language - 계정 언어 저장
     *
     * @throws ApiException 지원하지 않는 언어면 400 LANGUAGE_UNSUPPORTED
     */
    @PutMapping("/language")
    ResponseEntity<ProfileService.ProfileView> putLanguage(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody LanguageBody body) {
        String code = body.language().trim().toLowerCase();
        if (!texts.languages().contains(code)) throw ApiException.of(HttpStatus.BAD_REQUEST, "error.language_unsupported", "LANGUAGE_UNSUPPORTED");
        return noStore(profiles.setLanguage(user.id(), code));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().header("Cache-Control", "private, no-store").body(body);
    }
}
