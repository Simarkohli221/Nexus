package com.nexus.certificate;

import com.nexus.common.config.OpenApiConfig;
import com.nexus.common.web.AuthenticatedUser;
import com.nexus.common.web.CurrentUser;
import com.nexus.common.web.PublicEndpoint;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /api/certificate/{id}} (PDF) and the public {@code GET /api/verify/{id}}, as in Node. */
@Tag(name = "Certificates")
@RestController
@RequiredArgsConstructor
public class CertificateController {

    private final CertificateService service;

    @Operation(summary = "Download the No Dues certificate PDF of an approved application (owner or staff)")
    @SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME)
    @GetMapping("/certificate/{id}")
    public ResponseEntity<byte[]> download(@PathVariable String id, @CurrentUser AuthenticatedUser user) {
        byte[] pdf = service.generate(id, user);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .cacheControl(CacheControl.noStore().cachePrivate())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("certificate_" + id.trim().toLowerCase(java.util.Locale.ROOT) + ".pdf")
                        .build().toString())
                .body(pdf);
    }

    @Operation(summary = "Public certificate check (QR code target). Name and email are masked")
    @PublicEndpoint
    @GetMapping("/verify/{id}")
    public VerificationResponse verify(@PathVariable String id) {
        return service.verify(id);
    }
}
