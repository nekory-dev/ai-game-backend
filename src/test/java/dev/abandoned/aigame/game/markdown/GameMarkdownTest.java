package dev.abandoned.aigame.game.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.abandoned.aigame.game.markdown.GameMarkdown.MarkdownException;
import dev.abandoned.aigame.game.markdown.GameMarkdown.Record;
import java.util.List;
import org.junit.jupiter.api.Test;

/** GameMarkdown 파서의 값 읽기, 공백/개행 처리, 다중 레코드, 오류 메시지 위치 표기를 검증. */
class GameMarkdownTest {
    private static String value(Record r, String label) { return r.values().get(label).text(); }

    /** [1] 짧은 값과 코드 블록 긴 텍스트의 원문 그대로, 선언 순서대로 읽기 검증 */
    @Test
    void shortValuesAndLongTextsAreReadExactlyAndInOrder() {
        String text = "# Alex\n\nid: alex\n이름: Alex (Alex)\n배경:\n```\n첫 문단: 콜론도 그대로\n\n둘째 문단 \"따옴표\" 와 {{PLAYER_NAME}}\n```\n장비: 마지막\n";
        Record r = GameMarkdown.parseRecords("x.md", text).get(0);
        assertEquals("Alex", r.title());
        assertEquals(List.of("id", "이름", "배경", "장비"), List.copyOf(r.values().keySet()));
        assertEquals("첫 문단: 콜론도 그대로\n\n둘째 문단 \"따옴표\" 와 {{PLAYER_NAME}}", value(r, "배경"));
        assertEquals("마지막", value(r, "장비"));
    }

    /** [2] 코드 블록 경계 빈 줄과 값 앞뒤 공백만 제거, 들여쓰기 등 나머지 보존 검증 */
    @Test
    void blankLinesRightInsideTheFencesAndAroundValuesAreIgnoredButNothingElseIsTouched() {
        String text = "# t\n칸:  값  \n긴:\n```\n\n\n  들여쓰기는 남아요  \n둘째\n\n```\n";
        Record r = GameMarkdown.parseRecords("x.md", text).get(0);
        assertEquals("값", value(r, "칸"));
        assertEquals("  들여쓰기는 남아요  \n둘째", value(r, "긴"));
    }

    /** [3] CRLF 와 BOM 이 있어도 읽은 값 동일 검증 */
    @Test
    void windowsLineEndingsAndAByteOrderMarkDoNotChangeTheValues() {
        String unix = "# t\n칸: 값\n긴:\n```\n가\n\n나\n```\n";
        String windows = "﻿" + unix.replace("\n", "\r\n");
        assertEquals(value(GameMarkdown.parseRecords("a", unix).get(0), "긴"), value(GameMarkdown.parseRecords("b", windows).get(0), "긴"));
        assertEquals("값", value(GameMarkdown.parseRecords("b", windows).get(0), "칸"));
    }

    /** [4] 다중 레코드 분리, 인용(>) 메모 무시 검증 */
    @Test
    void severalRecordsAndNotesAreFine() {
        List<Record> records = GameMarkdown.parseRecords("p.md", "# 하나\n> 메모는 무시\n칸: 1\n\n# 둘\n칸: 2\n");
        assertEquals(2, records.size());
        assertEquals("2", value(records.get(1), "칸"));
    }

    /** [5] 중복 키, 값 없음, 닫히지 않은 블록 등 오류 시 파일명과 줄 번호 표기 검증 */
    @Test
    void problemsNameTheFileAndTheLine() {
        MarkdownException duplicate = assertThrows(MarkdownException.class, () -> GameMarkdown.parseRecords("noa.md", "# r\n칸: 1\n칸: 2\n"));
        assertTrue(duplicate.getMessage().startsWith("noa.md 3번째 줄"), duplicate.getMessage());
        MarkdownException noValue = assertThrows(MarkdownException.class, () -> GameMarkdown.parseRecords("noa.md", "# r\n칸:\n다음 줄\n"));
        assertTrue(noValue.getMessage().contains("noa.md 2번째 줄"), noValue.getMessage());
        MarkdownException open = assertThrows(MarkdownException.class, () -> GameMarkdown.parseRecords("noa.md", "# r\n칸:\n```\n끝나지 않는 글\n"));
        assertTrue(open.getMessage().contains("끝나지 않아요"), open.getMessage());
        MarkdownException stray = assertThrows(MarkdownException.class, () -> GameMarkdown.parseRecords("noa.md", "# r\n그냥 한 줄\n"));
        assertTrue(stray.getMessage().contains("noa.md 2번째 줄"), stray.getMessage());
        assertThrows(MarkdownException.class, () -> GameMarkdown.parseRecords("noa.md", "칸: 제목 없이 시작\n"));
        assertThrows(MarkdownException.class, () -> GameMarkdown.parseRecords("noa.md", "# r\n칸:\n```\n\n```\n"));
        assertThrows(MarkdownException.class, () -> GameMarkdown.parseRecords("noa.md", ""));
    }
}
