package dev.abandoned.aigame.profile.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;

/** 계정 프로필 (user_profile): 닉네임, 식별 번호, 선택 입력 생년월일. 게임과 AI 호출에는 쓰이지 않는다. */
@Entity
@Table(name = "user_profile")
public class UserProfile {

    @Id
    @Column(name = "user_id")
    private Long userId;

    @Column(nullable = false, length = 16)
    private String nickname;

    @Column(nullable = false, length = 4)
    private String tag;

    @Column(name = "birth_date")
    private LocalDate birthDate;

    @Column(name = "birth_date_updated_at")
    private Long birthDateUpdatedAt;

    @Column(name = "title_theme", length = 16)
    private String titleTheme;

    @Column(name = "title_theme_at")
    private Long titleThemeAt;

    @Column(name = "splash_variant", length = 16)
    private String splashVariant;

    @Column(length = 8)
    private String language;

    @Column(name = "created_at", nullable = false, updatable = false)
    private long createdAt;

    @Column(name = "updated_at", nullable = false)
    private long updatedAt;

    protected UserProfile() {
    }

    /** [1] 닉네임과 식별 번호 변경 */
    public void rename(String nickname, String tag, long now) {
        this.nickname = nickname;
        this.tag = tag;
        this.updatedAt = now;
    }

    /** [2] 생년월일 변경 (값이 바뀔 때만 입력 시각 갱신, null 이면 삭제) */
    public void changeBirthDate(LocalDate birthDate, long now) {
        if (java.util.Objects.equals(this.birthDate, birthDate)) return;
        this.birthDate = birthDate;
        this.birthDateUpdatedAt = birthDate == null ? null : now;
        this.updatedAt = now;
    }

    /** [3] 타이틀 테마 기록 (이용자의 선택이나 이스터에그 발동 중 가장 최근 값) */
    public void chooseTitleTheme(String theme, long now) {
        this.titleTheme = theme;
        this.titleThemeAt = now;
    }

    /** [3-1] 시작 화면 종류 기록 (이용자의 선택) */
    public void chooseSplashVariant(String variant, long now) {
        this.splashVariant = variant;
        this.updatedAt = now;
    }

    /** [4] 계정 언어 기록 */
    public void chooseLanguage(String language, long now) {
        this.language = language;
        this.updatedAt = now;
    }

    public String getLanguage() { return language; }
    public String getTitleTheme() { return titleTheme; }
    public String getSplashVariant() { return splashVariant; }
    public Long getTitleThemeAt() { return titleThemeAt; }
    public Long getUserId() { return userId; }
    public String getNickname() { return nickname; }
    public String getTag() { return tag; }
    public LocalDate getBirthDate() { return birthDate; }
    public Long getBirthDateUpdatedAt() { return birthDateUpdatedAt; }
    public long getCreatedAt() { return createdAt; }
    public long getUpdatedAt() { return updatedAt; }
}
