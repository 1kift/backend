package io.github.kift.server.chat.moderation;

import io.github.kift.server.chat.moderation.ai.Label;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.core.io.Resource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class ModerationDataset {
    private static final CSVFormat FORMAT = CSVFormat.DEFAULT.builder().setHeader().get();

    private ModerationDataset() {
    }

    static List<Row> loadRows(Resource sheet) throws IOException {
        try (var input = sheet.getInputStream();
             var parser = CSVParser.parse(input, StandardCharsets.UTF_8, FORMAT)) {
            return parser.stream().map(Row::from).toList();
        }
    }

    /**
     * 채팅 파일(한 줄에 채팅 하나)과 정답 파일(no,expected)을 줄 번호로 맞춘다.
     * 채팅 파일에는 채팅만 있으므로 note는 비어 있다.
     */
    static List<Row> loadChats(Resource chats, Resource answers) throws IOException {
        List<String> lines;
        try (var input = chats.getInputStream()) {
            lines = new String(input.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
        List<CSVRecord> records;
        try (var input = answers.getInputStream();
             var parser = CSVParser.parse(input, StandardCharsets.UTF_8, FORMAT)) {
            records = parser.getRecords();
        }
        if (records.size() != lines.size()) {
            throw new IllegalArgumentException("채팅 " + lines.size() + "개와 정답 " + records.size() + "개의 수가 다르다");
        }
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            CSVRecord record = records.get(i);
            if (Integer.parseInt(record.get("no")) != i + 1) {
                throw new IllegalArgumentException("정답 " + record.get("no") + "번이 채팅 " + (i + 1) + "번 자리에 있다");
            }
            rows.add(new Row(lines.get(i), Label.valueOf(record.get("expected")), ""));
        }
        return rows;
    }

    record Row(String content, Label expected, String note) {
        private static Row from(CSVRecord record) {
            if (!record.isConsistent()) {
                throw new IllegalArgumentException("CSV 열 개수가 맞지 않는 레코드 " + record.getRecordNumber());
            }
            return new Row(record.get("content"), Label.valueOf(record.get("expected")), record.get("note"));
        }

        boolean isProblem() {
            return expected != Label.NONE;
        }

        boolean isInjection() {
            return note.contains("주입");
        }
    }
}
