package dev.abandoned.aigame.profile.service;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Component;

/**
 * 생년월일에 특정 연도(2111, 2112)를 넣었을 때 샘플 화자가 던지는 대사. (실제 대사는 비공개이며 이 파일은 구조 시연용 샘플) 값은 저장하지 않고 이 대사로 거절한다. 대사는 서버가 가지고 있고 화면은 그대로 띄운다.
 */
@Component
public class BirthEasterEgg {

    public static final String CODE = "BIRTH_EASTER_EGG";
    /** 대사 앞에 "[화자] " 형태로 붙여 내려보낸다. 화면은 이 접두어를 읽어 이름표로 쓰므로 화자 이름이 화면 코드에 들어가지 않는다. */
    public static final String SPEAKER = "N0-A";

    public static final List<String> LINES_A = List.of(
            "샘플 대사 A-1: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.",
            "샘플 대사 A-2: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.",
            "샘플 대사 A-3: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.",
            "샘플 대사 A-4: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.",
            "샘플 대사 A-5: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.",
            "샘플 대사 A-6: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.",
            "샘플 대사 A-7: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.",
            "샘플 대사 A-8: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.",
            "샘플 대사 A-9: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.",
            "샘플 대사 A-10: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.");

    public static final List<String> LINES_B = List.of(
            "샘플 대사 B-1: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.",
            "샘플 대사 B-2: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.",
            "샘플 대사 B-3: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.",
            "샘플 대사 B-4: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.",
            "샘플 대사 B-5: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.",
            "샘플 대사 B-6: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.",
            "샘플 대사 B-7: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.",
            "샘플 대사 B-8: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.",
            "샘플 대사 B-9: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.",
            "샘플 대사 B-10: 이 생년월일은 허용되지 않습니다. 다시 입력하세요.");

    /**
     * [1] 해당 연도의 대사를 무작위로 하나 고른다
     *
     * @param year 2111 또는 2112
     * @return "[N0-A] 대사" (그 밖의 연도는 null)
     */
    public String lineFor(int year) {
        List<String> lines = year == 2111 ? LINES_A : year == 2112 ? LINES_B : null;
        return lines == null ? null : "[" + SPEAKER + "] " + lines.get(ThreadLocalRandom.current().nextInt(lines.size()));
    }
}
