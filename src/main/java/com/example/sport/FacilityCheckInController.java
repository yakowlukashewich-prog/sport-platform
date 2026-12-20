package com.example.sport;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.qrcode.QRCodeWriter;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.Principal;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.UUID;
import java.util.List;
import java.util.Map;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import javax.imageio.ImageIO;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import org.springframework.beans.factory.annotation.Value;

@Controller
class FacilityCheckInController {
    private static final ZoneId MINSK = ZoneId.of("Europe/Minsk");
    private final FacilityCheckIn checkIn;
    private final FacilityVisits visits;
    private final AccountRepository accounts;

    private final CheckInEvents liveEvents;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(MINSK);
    private final String publicUrl;

    FacilityCheckInController(FacilityCheckIn checkIn, FacilityVisits visits, AccountRepository accounts,
                              CheckInEvents liveEvents, @Value("${sport.public-url:}") String publicUrl) {
        this.checkIn = checkIn;
        this.visits = visits;
        this.accounts = accounts;
        this.liveEvents = liveEvents;
        this.publicUrl = publicUrl.strip();
    }

    private String checkInLink(String token) {
        String base = publicUrl.isEmpty()
                ? ServletUriComponentsBuilder.fromCurrentContextPath().toUriString()
                : publicUrl.replaceAll("/+$", "");
        return base + "/check-in/" + token;
    }

    @GetMapping("/staff/check-in")
    String screens(Principal principal, Model model) {
        Account account = SecurityConfiguration.currentAccount(accounts, principal);
        var facilities = "ADMIN".equals(account.role()) ? visits.facilities() : visits.assignedFacilities(account.id());
        if (facilities.isEmpty() && !"ADMIN".equals(account.role())) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        model.addAttribute("facilities", facilities);
        return "check-in-screens";
    }

    @GetMapping("/staff/check-in/{id}")
    String screen(Principal principal, @PathVariable long id, Model model) {
        Account account = SecurityConfiguration.currentAccount(accounts, principal);
        var facilities = "ADMIN".equals(account.role()) ? visits.facilities() : visits.assignedFacilities(account.id());
        model.addAttribute("facility", facilities.stream().filter(f -> f.id() == id).findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN)));
        return "check-in-screen";
    }

    @GetMapping(value = "/staff/check-in/{id}/qr", produces = MediaType.IMAGE_PNG_VALUE)
    ResponseEntity<byte[]> qr(Principal principal, @PathVariable long id) throws IOException, WriterException {
        Account account = SecurityConfiguration.currentAccount(accounts, principal);
        String token = checkIn.code(id, account.id(), "ADMIN".equals(account.role()));
        if (token == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String link = checkInLink(token);
        var matrix = new QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 340, 340);
        var image = new BufferedImage(matrix.getWidth(), matrix.getHeight(), BufferedImage.TYPE_BYTE_BINARY);
        for (int y = 0; y < matrix.getHeight(); y++) {
            for (int x = 0; x < matrix.getWidth(); x++) image.setRGB(x, y, matrix.get(x, y) ? 0xff000000 : 0xffffffff);
        }
        var png = new ByteArrayOutputStream();
        ImageIO.write(image, "png", png);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(png.toByteArray());
    }

    @GetMapping("/check-in/{token}")
    String confirmation(@PathVariable UUID token, Model model) {
        var facility = checkIn.find(token, OffsetDateTime.now(MINSK));
        facility.ifPresent(value -> model.addAttribute("facility", value));
        model.addAttribute("token", token);
        if (facility.isEmpty()) model.addAttribute("notice", "Код истёк. Отсканируйте текущий QR-код у входа.");
        return "check-in";
    }

    @PostMapping("/check-in/{token}")
    String confirm(Principal principal, @PathVariable UUID token, Model model) {
        Account account = SecurityConfiguration.currentAccount(accounts, principal);
        var facility = checkIn.find(token, OffsetDateTime.now(MINSK));
        long visitor = account.id();
        var result = visits.checkIn(token, visitor);
        String notice = switch (result) {
            case ADMITTED -> "Вход разрешён. Списано одно занятие и начислен один балл.";
            case ALREADY_REGISTERED -> "Вход уже зарегистрирован сегодня.";
            case NO_VISITS -> "Вход не подтверждён. В абонементе нет занятий.";
            case EXPIRED -> "Код истёк. Отсканируйте текущий QR-код у входа.";
        };
        model.addAttribute("notice", notice);
        facility.ifPresent(f -> liveEvents.publish(f.id(), account.fullName(),
            switch (result) {
                case ADMITTED -> "admitted";
                case ALREADY_REGISTERED -> "duplicate";
                default -> "denied";
            },
            notice, TIME.format(Instant.now())));
        return "check-in";
    }

    @GetMapping("/staff/check-in/{id}/link")
    ResponseEntity<Map<String, String>> link(Principal principal, @PathVariable long id) {
        Account account = SecurityConfiguration.currentAccount(accounts, principal);
        String token = checkIn.code(id, account.id(), "ADMIN".equals(account.role()));
        if (token == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("url", checkInLink(token)));
    }

    @GetMapping(value = "/staff/check-in/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter events(Principal principal, @PathVariable long id,
                      @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId,
                      HttpServletResponse response) {
        requireFacility(principal, id);
        response.setHeader("X-Accel-Buffering", "no"); // отключает буферизацию nginx-прокси, если он есть
        response.setHeader("Cache-Control", "no-cache");
        long since = -1;
        if (lastEventId != null) {
            try { since = Long.parseLong(lastEventId); } catch (NumberFormatException ignored) {}
        }
        return liveEvents.subscribe(id, since);
    }

    @GetMapping("/staff/check-in/{id}/recent")
    @ResponseBody
    List<CheckInEvents.Event> recent(Principal principal, @PathVariable long id,
                                     @RequestParam(defaultValue = "0") long since) {
        requireFacility(principal, id);
        return liveEvents.recent(id, since);
    }

    private void requireFacility(Principal principal, long id) {
        Account account = SecurityConfiguration.currentAccount(accounts, principal);
        var facilities = "ADMIN".equals(account.role()) ? visits.facilities() : visits.assignedFacilities(account.id());
        if (facilities.stream().noneMatch(f -> f.id() == id)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
}
