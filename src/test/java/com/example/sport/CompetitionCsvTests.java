package com.example.sport;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import static org.junit.jupiter.api.Assertions.*;

class CompetitionCsvTests {
    @Test
    void importsEventAndParticipants() {
        String csv = "\uFEFFВид спорта;Бег;;\nНазвание;Кубок;;\nМесто проведения;Минск;;\nДата;15.05.2026;;\n"
            + "ФИО;результат;место;разряд/звание\nАнна Иванова;12,3;1;КМС\nИван Петров;13,4;2;";
        var protocol = CompetitionCsv.read(new MockMultipartFile("csv", csv.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertEquals("Кубок", protocol.name());
        assertEquals("2026-05-15", protocol.date().toString());
        assertEquals(2, protocol.rows().size());
        assertEquals("Иван Петров", protocol.rows().getLast().email());
    }
}
