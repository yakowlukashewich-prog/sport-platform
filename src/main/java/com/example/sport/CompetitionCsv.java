package com.example.sport;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.apache.commons.csv.CSVFormat;
import org.springframework.web.multipart.MultipartFile;

final class CompetitionCsv {
    static final int MAX_ROWS = 200;
    static final String EXAMPLE = "email,result,place,distinction\r\nathlete@example.test,12.40,1,\r\n";
    private static final List<String> REQUIRED = List.of("email", "result", "place");

    private CompetitionCsv() {}

    static List<CompetitionController.Entry> read(MultipartFile file) {
        if (file.isEmpty() || file.getSize() > 256 * 1024) {
            throw new IllegalArgumentException("Выберите CSV-файл размером до 256 КБ.");
        }
        var rows = new ArrayList<CompetitionController.Entry>();
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file.getBytes())).toString();
            if (text.startsWith("\uFEFF")) text = text.substring(1);
            var format = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).setTrim(true).build();
            try (var parser = format.parse(new StringReader(text))) {
                var header = parser.getHeaderNames();
                if (!header.equals(REQUIRED) && !header.equals(List.of("email", "result", "place", "distinction"))) {
                    throw new IllegalArgumentException("Заголовок CSV должен быть email,result,place или email,result,place,distinction.");
                }
                for (var row : parser) {
                    if (rows.size() >= MAX_ROWS) throw new IllegalArgumentException("Допустимо не более 200 участников.");
                    if (!row.isConsistent()) {
                        throw new IllegalArgumentException("Строка участника " + (rows.size() + 1)
                            + ". Количество значений не совпадает с заголовком CSV.");
                    }
                    rows.add(new CompetitionController.Entry(row.get("email"), row.get("result"), row.get("place"),
                        header.size() == 4 ? row.get("distinction") : ""));
                }
            }
        } catch (IOException | IllegalStateException exception) {
            throw new IllegalArgumentException("Не удалось прочитать CSV. Проверьте кодировку UTF-8, разделители и кавычки.", exception);
        }
        if (rows.isEmpty()) throw new IllegalArgumentException("Добавьте в CSV хотя бы одного участника.");
        return rows;
    }
}
