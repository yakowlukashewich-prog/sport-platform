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
    record Protocol(String sport, String name, String venue, java.time.LocalDate date,
                    List<CompetitionController.Entry> rows) {}

    private CompetitionCsv() {}

    static Protocol read(MultipartFile file) {
        if (file.isEmpty() || file.getSize() > 256 * 1024) {
            throw new IllegalArgumentException("Выберите CSV-файл размером до 256 КБ.");
        }
        var rows = new ArrayList<CompetitionController.Entry>();
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file.getBytes())).toString();
            if (text.startsWith("\uFEFF")) text = text.substring(1);
            var format = CSVFormat.DEFAULT.builder().setDelimiter(text.lines().findFirst().orElse("").contains(";") ? ';' : ',')
                .setIgnoreEmptyLines(false).setTrim(true).build();
            try (var parser = format.parse(new StringReader(text))) {
                var records = parser.getRecords();
                if (records.size() < 6) throw new IllegalArgumentException("После заголовка в строке 5 добавьте участников.");
                var labels = List.of("Вид спорта", "Название", "Место проведения", "Дата");
                for (int i = 0; i < 4; i++) {
                    var r = records.get(i);
                    if (r.size() < 2 || !labels.get(i).equalsIgnoreCase(r.get(0)) || (i != 2 && r.get(1).isBlank()))
                        throw new IllegalArgumentException("Проверьте строку " + (i + 1) + " — " + labels.get(i));
                }
                var header = records.get(4);
                if (header.size() != 4 || !String.join(";", header).equalsIgnoreCase("ФИО;результат;место;разряд/звание"))
                    throw new IllegalArgumentException("Проверьте названия четырёх столбцов в строке 5.");
                for (int i = 5; i < records.size(); i++) {
                    var row = records.get(i);
                    if (rows.size() >= MAX_ROWS) throw new IllegalArgumentException("Допустимо не более 200 участников.");
                    if (row.size() < 3 || row.size() > 4)
                        throw new IllegalArgumentException("Проверьте число столбцов в строке " + (i + 1));
                    rows.add(new CompetitionController.Entry(row.get(0), row.get(1), row.get(2), row.size() == 4 ? row.get(3) : ""));
                }
                var date = java.time.LocalDate.parse(records.get(3).get(1), java.time.format.DateTimeFormatter
                    .ofPattern("dd.MM.uuuu").withResolverStyle(java.time.format.ResolverStyle.STRICT));
                return new Protocol(records.get(0).get(1), records.get(1).get(1), records.get(2).get(1), date, rows);
            }
        } catch (java.time.format.DateTimeParseException ex) {
            throw new IllegalArgumentException("Укажите дату в формате ДД.ММ.ГГГГ.");
        } catch (IOException | IllegalStateException ex) {
            throw new IllegalArgumentException("Проверьте кодировку UTF-8 и разделители CSV.", ex);
        }
    }
}
