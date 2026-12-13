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

@Controller
class FacilityCheckInController {
    private static final ZoneId MINSK = ZoneId.of("Europe/Minsk");
    private final FacilityCheckIn checkIn;
    private final FacilityVisits visits;
    private final AccountRepository accounts;

    FacilityCheckInController(FacilityCheckIn checkIn, FacilityVisits visits, AccountRepository accounts) {
        this.checkIn = checkIn;
        this.visits = visits;
        this.accounts = accounts;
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
        String link = ServletUriComponentsBuilder.fromCurrentContextPath().pathSegment("check-in", token).build().toUriString();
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
        long visitor = SecurityConfiguration.currentAccount(accounts, principal).id();
        var result = visits.checkIn(token, visitor);
        model.addAttribute("notice", switch (result) {
            case ADMITTED -> "Вход разрешён. Списано одно занятие и начислен один балл.";
            case ALREADY_REGISTERED -> "Вход уже зарегистрирован сегодня.";
            case NO_VISITS -> "Вход не подтверждён. В абонементе нет занятий.";
            case EXPIRED -> "Код истёк. Отсканируйте текущий QR-код у входа.";
        });
        return "check-in";
    }
}
