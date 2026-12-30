package com.justkidding.web;

import com.justkidding.game.GameException;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The photos that players show to those they fooled. The browser makes them small JPEGs. */
@RestController
class FaceController {
    static final int MAX_BYTES = 50_000;
    private static final String TOKEN_HEADER = "X-Seat-Token";

    private final GameSocketHandler games;

    FaceController(GameSocketHandler games) {
        this.games = games;
    }

    @PutMapping("/face")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void upload(@RequestHeader(TOKEN_HEADER) String token, InputStream body) throws IOException {
        byte[] image = body.readNBytes(MAX_BYTES + 1);
        if (image.length > MAX_BYTES) throw new GameException("That photo is too large.");
        if (!isJpeg(image)) throw new GameException("That is not a photo.");
        games.setFace(token, image);
    }

    @DeleteMapping("/face")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@RequestHeader(TOKEN_HEADER) String token) {
        games.setFace(token, null);
    }

    @GetMapping("/faces/{id}")
    ResponseEntity<byte[]> show(@PathVariable String id) {
        byte[] image = games.face(id);
        if (image == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG)
            .header("X-Content-Type-Options", "nosniff")
            .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate())
            .body(image);
    }

    @ExceptionHandler
    ResponseEntity<String> refuse(GameException e) {
        return ResponseEntity.badRequest().contentType(MediaType.TEXT_PLAIN).body(e.getMessage());
    }

    private static boolean isJpeg(byte[] image) {
        return image.length > 3 && image[0] == (byte) 0xFF && image[1] == (byte) 0xD8 && image[2] == (byte) 0xFF;
    }
}
