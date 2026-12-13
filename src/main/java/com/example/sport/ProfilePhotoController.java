package com.example.sport;

import java.io.IOException;
import java.security.Principal;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
class ProfilePhotoController {
    private final AccountRepository accounts;
    private final ProfilePhotos photos;
    private final FacilityVisits visits;
    private final ProfileDirectory directory;
    private final Competitions competitions;

    ProfilePhotoController(AccountRepository accounts, ProfilePhotos photos, FacilityVisits visits,
                           ProfileDirectory directory, Competitions competitions) {
        this.accounts = accounts;
        this.photos = photos;
        this.visits = visits;
        this.directory = directory;
        this.competitions = competitions;
    }

    @PostMapping("/settings/photo")
    String upload(Principal principal, @RequestParam MultipartFile photo, RedirectAttributes flash) {
        long account = SecurityConfiguration.currentAccount(accounts, principal).id();
        try {
            photos.save(account, photos.prepare(photo));
            flash.addFlashAttribute("photoNotice", "Фото профиля сохранено.");
        } catch (IOException exception) {
            flash.addFlashAttribute("photoNotice", "Выберите фото JPEG или PNG до 2 МБ и до 4096 × 4096 пикселей.");
        }
        return "redirect:/settings";
    }

    @PostMapping("/settings/photo/remove")
    String remove(Principal principal, RedirectAttributes flash) {
        photos.remove(SecurityConfiguration.currentAccount(accounts, principal).id());
        flash.addFlashAttribute("photoNotice", "Фото профиля удалено.");
        return "redirect:/settings";
    }

    @GetMapping("/profile-photos/{id}")
    ResponseEntity<byte[]> photo(Principal principal, @PathVariable long id) {
        Account viewer = SecurityConfiguration.currentAccount(accounts, principal);
        boolean allowed = viewer.id() == id || "ADMIN".equals(viewer.role())
            || !visits.assignedFacilities(viewer.id()).isEmpty()
            || (directory.isObserver(viewer.id()) && competitions.hasResults(id));
        if (!allowed) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        byte[] data = photos.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_JPEG).body(data);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    String oversized(RedirectAttributes flash) {
        flash.addFlashAttribute("photoNotice", "Размер файла должен быть не больше 2 МБ.");
        return "redirect:/settings";
    }
}
