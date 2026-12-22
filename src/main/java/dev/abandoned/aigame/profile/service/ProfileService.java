package dev.abandoned.aigame.profile.service;

import dev.abandoned.aigame.common.ApiException;
import dev.abandoned.aigame.profile.entity.UserProfile;
import dev.abandoned.aigame.profile.repository.UserProfileRepository;
import java.text.Normalizer;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 계정 프로필(닉네임, 식별 번호, 생년월일). 입력 검증과 저장은 모두 이 서비스가 하고 화면은 표시만 한다. */
@Service
public class ProfileService {

    /** 화면에 표시하는 이름 (닉네임#번호). 생년월일은 포함하지 않는다. */
    public record Display(String nickname, String tag) {}

    /** 설정 화면용 프로필 (생년월일 포함, 이 응답만 생년월일을 돌려준다). */
    public record ProfileView(String nickname, String tag, LocalDate birthDate, String language) {}

    static final String DEFAULT_NICKNAME = "NOMAD";
    static final LocalDate MIN_BIRTH = LocalDate.of(1000, 1, 1);   // MySQL DATE 의 하한
    static final ZoneId KST = ZoneId.of("Asia/Seoul");
    static final String NICKNAME_MESSAGE = "닉네임은 2~16자의 한글, 영문, 숫자, 공백, _, - 만 쓸 수 있습니다. (공백은 단어 사이에 하나씩)";
    /** 글자나 숫자, _, - 로 이루어진 단어를 공백 하나로 잇는 형태 (앞뒤 공백과 연속 공백 불가) */
    private static final Pattern NICKNAME = Pattern.compile("^[\\p{L}\\p{N}_-]+( [\\p{L}\\p{N}_-]+)*$");
    private static final int TAG_RETRIES = 40;

    private final UserProfileRepository profiles;
    private final BirthEasterEgg easterEgg;
    private final Clock clock;

    @Autowired
    public ProfileService(UserProfileRepository profiles, BirthEasterEgg easterEgg) {
        this(profiles, easterEgg, Clock.system(KST));
    }

    /** 테스트에서 시각을 고정하기 위한 생성자. */
    ProfileService(UserProfileRepository profiles, BirthEasterEgg easterEgg, Clock clock) {
        this.profiles = profiles;
        this.easterEgg = easterEgg;
        this.clock = clock;
    }

    /** [1] 가입 직후 기본 프로필 생성 (기본 닉네임과 무작위 식별 번호) */
    @Transactional
    public void createFor(long userId) {
        for (int i = 0; i < TAG_RETRIES; i++) {
            if (profiles.insertIfFree(userId, DEFAULT_NICKNAME, randomTag(), clock.millis()) == 1 || profiles.existsById(userId)) return;
        }
        throw new IllegalStateException("식별 번호를 배정하지 못했습니다.");
    }

    /** [2] 표시 이름 조회 (프로필이 없으면 기본값으로 만든다) */
    @Transactional
    public Display display(long userId) {
        UserProfile p = ensure(userId);
        return new Display(p.getNickname(), p.getTag());
    }

    /** [3] 설정 화면용 프로필 조회 */
    @Transactional
    public ProfileView view(long userId) {
        UserProfile p = ensure(userId);
        return new ProfileView(p.getNickname(), p.getTag(), p.getBirthDate(), p.getLanguage());
    }

    /**
     * [4] 닉네임과 생년월일 저장
     *
     * 닉네임이 바뀌어 같은 닉네임의 다른 계정과 번호가 겹치면 번호를 새로 뽑는다. birthDate 가 null 이면 삭제.
     *
     * @throws dev.abandoned.aigame.common.ApiException 400 NICKNAME_INVALID, BIRTH_INVALID(1000년 이전, 미래), BIRTH_EASTER_EGG(2111, 2112년)
     */
    @Transactional
    public ProfileView update(long userId, String nickname, LocalDate birthDate) {
        String name = normalize(nickname);
        checkBirthDate(birthDate);
        UserProfile p = ensure(userId);
        long now = clock.millis();
        if (!name.equalsIgnoreCase(p.getNickname()) || !name.equals(p.getNickname())) {
            String tag = p.getTag();
            for (int i = 0; i < TAG_RETRIES && profiles.existsByNicknameAndTag(name, tag) && !sameAccount(name, p); i++) tag = randomTag();
            p.rename(name, tag, now);
        }
        p.changeBirthDate(birthDate, now);
        try {
            profiles.saveAndFlush(p);
        } catch (DataIntegrityViolationException e) {
            throw ApiException.of(HttpStatus.CONFLICT, "error.try_later");
        }
        return new ProfileView(p.getNickname(), p.getTag(), p.getBirthDate(), p.getLanguage());
    }

    /**
     * [4-1] 계정 언어 저장
     *
     * 지원 언어인지는 호출하는 쪽이 확인한다. 같은 값이면 변경하지 않는다.
     *
     * @param language 지원 언어 코드 (ko, en, ja)
     */
    @Transactional
    public ProfileView setLanguage(long userId, String language) {
        UserProfile p = ensure(userId);
        if (!language.equals(p.getLanguage())) {
            p.chooseLanguage(language, clock.millis());
            profiles.saveAndFlush(p);
        }
        return new ProfileView(p.getNickname(), p.getTag(), p.getBirthDate(), p.getLanguage());
    }

    /** [4-2] 계정 언어 조회 (정하지 않았으면 null) */
    @Transactional
    public String language(long userId) {
        return ensure(userId).getLanguage();
    }

    /** [5] 프로필 조회, 없으면 만든다 */
    private UserProfile ensure(long userId) {
        return profiles.findById(userId).orElseGet(() -> {
            createFor(userId);
            return profiles.findById(userId).orElseThrow();
        });
    }

    /** [6] 닉네임 정규화와 검증 (NFC, 앞뒤 공백 제거, 2~16자, 허용 문자) */
    private static String normalize(String nickname) {
        String name = nickname == null ? "" : Normalizer.normalize(nickname, Normalizer.Form.NFC).trim();
        int length = name.codePointCount(0, name.length());
        if (length < 2 || length > 16 || !NICKNAME.matcher(name).matches()) {
            throw ApiException.of(HttpStatus.BAD_REQUEST, "error.nickname_invalid", "NICKNAME_INVALID");
        }
        return name;
    }

    /** [7] 생년월일 검증: 2111, 2112년은 이스터에그 대사로 거절, 그 밖의 미래와 1000년 이전은 거절 */
    private void checkBirthDate(LocalDate birthDate) {
        if (birthDate == null) return;
        String line = easterEgg.lineFor(birthDate.getYear());
        if (line != null) throw new ApiException(HttpStatus.BAD_REQUEST, line, BirthEasterEgg.CODE);
        if (birthDate.isAfter(LocalDate.now(clock)) || birthDate.isBefore(MIN_BIRTH)) {
            throw ApiException.of(HttpStatus.BAD_REQUEST, "error.birth_invalid", "BIRTH_INVALID");
        }
    }

    /** 같은 (닉네임, 번호) 가 이 계정 자신의 것인지 (닉네임을 대소문자만 바꾸는 경우) */
    private static boolean sameAccount(String name, UserProfile p) {
        return name.equalsIgnoreCase(p.getNickname());
    }

    private static String randomTag() {
        return Integer.toString(ThreadLocalRandom.current().nextInt(1000, 10000));
    }
}
