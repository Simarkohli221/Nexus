package com.nexus.document;

import com.nexus.common.config.OpenApiConfig;
import com.nexus.common.web.AuthenticatedUser;
import com.nexus.common.web.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /api/zip/{id}}: the Node route, now with access control. */
@Tag(name = "Documents")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME)
@RestController
public class ZipController {

    private final DocumentArchiveService service;

    public ZipController(DocumentArchiveService service) {
        this.service = service;
    }

    @Operation(summary = "Download all stored documents of an application as a ZIP (owner, or staff whose "
            + "stage the application has reached); includes the certificate once approved")
    @GetMapping("/zip/{id}")
    public void download(@PathVariable String id, @CurrentUser AuthenticatedUser user, HttpServletResponse response)
            throws IOException {
        DocumentArchive archive = service.prepare(id, user);
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType("application/zip");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment().filename(archive.fileName()).build().toString());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store, private");
        response.setHeader("X-Content-Type-Options", "nosniff");
        service.write(archive, response.getOutputStream());
        response.flushBuffer();
    }
}
