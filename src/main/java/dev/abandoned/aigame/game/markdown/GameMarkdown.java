package dev.abandoned.aigame.game.markdown;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 마크다운으로 쓴 스토리 설정 파서. 마크다운 렌더러가 아니며 아래 줄 형식만 해석한다.
 * <pre>
 * # 레코드 제목                (한 파일에 레코드 하나 이상, 각 레코드는 "# " 로 시작)
 * > 메모                       (무시)
 * 칸 이름: 짧은 값
 * 칸 이름:
 * ```
 * 여러 줄 긴 글
 * ```
 * </pre>
 * 칸 순서가 곧 필드 순서. 긴 글은 ``` 두 줄 사이 내용을 그대로 취하되 양끝 빈 줄만 제거한다.
 * 오류는 항상 파일명과 줄 번호를 붙여 MarkdownException 으로 던진다.
 */
public final class GameMarkdown {
    private GameMarkdown() {}

    /** 마크다운 설정 오류 (파일명과 줄 번호 포함). */
    public static final class MarkdownException extends IllegalStateException {
        public MarkdownException(String source, int line, String message) {
            super(source + (line > 0 ? " " + line + "번째 줄" : "") + ": " + message);
        }
    }

    /** 값 하나와 시작 줄 번호. */
    public record Value(String text, int line) {}

    /** 레코드 하나: 제목, 시작 줄, 칸 이름별 값 (파일 순서 유지). */
    public record Record(String title, int line, LinkedHashMap<String, Value> values) {}

    private static final Pattern LABEL_LINE = Pattern.compile("^([^:`>#\\s-][^:]*):(?: +(.*))?$");

    /**
     * [1] 줄바꿈과 BOM 정규화
     *
     * <p>선행 BOM 제거, CRLF 와 CR 을 LF 로 통일.
     */
    public static String normalize(String text) {
        String t = text.startsWith("﻿") ? text.substring(1) : text;
        return t.replace("\r\n", "\n").replace('\r', '\n');
    }

    /**
     * [2] 레코드 파일 파싱
     *
     * <p>빈 줄과 메모(">")는 건너뛴다. 값은 한 줄 값 또는 ``` 로 감싼 긴 글.
     *
     * @param source 오류 메시지에 쓸 파일 경로
     * @param rawText 파일 원문
     * @return 파일 순서의 레코드 목록
     * @throws MarkdownException 형식 오류, 중복 칸, 미종결 긴 글, 내용 없음 시 발생
     */
    public static List<Record> parseRecords(String source, String rawText) {
        String[] lines = normalize(rawText).split("\n", -1);
        List<Record> records = new ArrayList<>();
        Record current = null;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int number = i + 1;
            if (line.isBlank() || line.startsWith(">")) continue;
            if (line.startsWith("# ")) {
                current = new Record(line.substring(2).strip(), number, new LinkedHashMap<>());
                records.add(current);
                continue;
            }
            if (current == null) throw new MarkdownException(source, number, "첫 줄은 '# 제목'이어야 해요: " + shorten(line));
            Matcher m = LABEL_LINE.matcher(line);
            if (!m.matches()) throw new MarkdownException(source, number, "'칸 이름: 값' 형태가 아니에요: " + shorten(line));
            String label = m.group(1).strip();
            String inline = m.group(2) == null ? "" : m.group(2).strip();
            String text;
            if (!inline.isEmpty()) {
                text = inline;
            } else {
                if (i + 1 >= lines.length || !lines[i + 1].equals("```")) {
                    throw new MarkdownException(source, number, "'" + label + ":' 뒤에 값이 없어요. 한 줄 값을 쓰거나, 다음 줄에 ``` 로 긴 글을 시작하세요");
                }
                int start = i + 2;
                int end = -1;
                for (int j = start; j < lines.length; j++) if (lines[j].equals("```")) { end = j; break; }
                if (end < 0) throw new MarkdownException(source, number, "'" + label + "'의 긴 글이 ``` 로 끝나지 않아요");
                text = trimBlankEdges(lines, start, end);
                if (text.isEmpty()) throw new MarkdownException(source, number, "'" + label + "'의 긴 글이 비어 있어요");
                i = end;
            }
            if (current.values().put(label, new Value(text, number)) != null) {
                throw new MarkdownException(source, number, "'" + label + "' 칸이 두 번 나와요 (" + current.title() + ")");
            }
        }
        if (records.isEmpty()) throw new MarkdownException(source, 0, "내용이 없어요 ('# 제목'으로 시작해야 해요)");
        return records;
    }

    /**
     * [3] 줄 범위의 앞뒤 빈 줄 제거 후 LF 로 결합
     */
    private static String trimBlankEdges(String[] lines, int from, int toExclusive) {
        int a = from;
        int b = toExclusive;
        while (a < b && lines[a].isBlank()) a++;
        while (b > a && lines[b - 1].isBlank()) b--;
        StringBuilder out = new StringBuilder();
        for (int i = a; i < b; i++) {
            if (i > a) out.append('\n');
            out.append(lines[i]);
        }
        return out.toString();
    }

    /**
     * [4] 오류 메시지용 줄 축약 (60자 초과 시 말줄임)
     */
    private static String shorten(String line) {
        return line.length() > 60 ? line.substring(0, 60) + "…" : line;
    }
}
