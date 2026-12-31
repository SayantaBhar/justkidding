package com.justkidding.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import org.springframework.web.util.HtmlUtils;

/** The page needs to know its own address, because link previews only work with a full image URL. */
@RestController
class PageController {
    private final Resource page;

    PageController(@Value("classpath:/static/index.html") Resource page) {
        this.page = page;
    }

    @GetMapping({"/", "/index.html"})
    ResponseEntity<String> show() throws IOException {
        String address = ServletUriComponentsBuilder.fromCurrentContextPath().toUriString();
        return ResponseEntity.ok()
            .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
            .cacheControl(CacheControl.noCache())
            .body(page.getContentAsString(StandardCharsets.UTF_8).replace("{address}", HtmlUtils.htmlEscape(address)));
    }
}
