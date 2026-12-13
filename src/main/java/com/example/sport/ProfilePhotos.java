package com.example.sport;

import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Optional;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
class ProfilePhotos {
    static final long MAX_UPLOAD_BYTES = 2 * 1024 * 1024;
    private static final int MAX_INPUT_SIDE = 4096;
    private static final int DISPLAY_SIDE = 256;

    private final JdbcClient jdbc;

    ProfilePhotos(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    byte[] prepare(MultipartFile upload) throws IOException {
        if (upload.isEmpty() || upload.getSize() > MAX_UPLOAD_BYTES) {
            throw new IOException("Upload size is outside the allowed range");
        }
        try (var input = upload.getInputStream(); var stream = new MemoryCacheImageInputStream(input)) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) {
                throw new IOException("Unsupported image");
            }
            var reader = readers.next();
            try {
                String format = reader.getFormatName();
                if (!format.equalsIgnoreCase("JPEG") && !format.equalsIgnoreCase("PNG")) {
                    throw new IOException("Unsupported image format");
                }
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > MAX_INPUT_SIDE || height > MAX_INPUT_SIDE) {
                    throw new IOException("Image dimensions are outside the allowed range");
                }
                double scale = Math.min(1.0, DISPLAY_SIDE / (double) Math.max(width, height));
                int displayWidth = Math.max(1, (int) Math.round(width * scale));
                int displayHeight = Math.max(1, (int) Math.round(height * scale));
                var photo = new BufferedImage(displayWidth, displayHeight, BufferedImage.TYPE_INT_RGB);
                var graphics = photo.createGraphics();
                try {
                    graphics.setColor(Color.WHITE);
                    graphics.fillRect(0, 0, displayWidth, displayHeight);
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    var readParameters = reader.getDefaultReadParam();
                    int step = Math.max(1, Math.max(width, height) / DISPLAY_SIDE);
                    readParameters.setSourceSubsampling(step, step, 0, 0);
                    graphics.drawImage(reader.read(0, readParameters), 0, 0, displayWidth, displayHeight, null);
                } finally {
                    graphics.dispose();
                }
                var data = new ByteArrayOutputStream();
                if (!ImageIO.write(photo, "JPEG", data)) {
                    throw new IOException("JPEG writer unavailable");
                }
                return data.toByteArray();
            } finally {
                reader.dispose();
            }
        }
    }

    boolean exists(long account) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM profile_photos WHERE account_id = :account)")
            .param("account", account).query(Boolean.class).single();
    }

    Optional<byte[]> find(long account) {
        return jdbc.sql("SELECT image_data FROM profile_photos WHERE account_id = :account")
            .param("account", account).query((row, index) -> row.getBytes(1)).optional();
    }

    @Transactional
    void save(long account, byte[] data) {
        lockAccount(account);
        int updated = jdbc.sql("UPDATE profile_photos SET image_data = :data WHERE account_id = :account")
            .param("account", account).param("data", data).update();
        if (updated == 0) {
            jdbc.sql("INSERT INTO profile_photos (account_id, image_data) VALUES (:account, :data)")
                .param("account", account).param("data", data).update();
        }
    }

    @Transactional
    void remove(long account) {
        lockAccount(account);
        jdbc.sql("DELETE FROM profile_photos WHERE account_id = :account").param("account", account).update();
    }

    private void lockAccount(long account) {
        jdbc.sql("SELECT id FROM accounts WHERE id = :account FOR UPDATE")
            .param("account", account).query(Long.class).single();
    }
}
