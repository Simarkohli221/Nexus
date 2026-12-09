package com.nexus.document;

import com.nexus.application.dto.ApplicationMessageResponse;
import com.nexus.common.config.OpenApiConfig;
import com.nexus.common.web.AuthenticatedUser;
import com.nexus.common.web.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Application documents. Files are only reachable through these authenticated endpoints;
 * there is no public {@code /uploads/**}.
 */
@Tag(name = "Documents")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME)
@RestController
@RequestMapping("/applications/{id}")
public class DocumentController {

    private final DocumentService service;

    public DocumentController(DocumentService service) {
        this.service = service;
    }

    @Operation(summary = "Upload (or replace, while at the lab stage) one document: multipart fields "
            + "'document' (PDF/JPEG/PNG, at most 5 MB) and 'type' (id, library or lab). Runs OCR and AI analysis")
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApplicationMessageResponse upload(@PathVariable String id, @CurrentUser AuthenticatedUser user,
                                             @RequestParam(value = "type", required = false) String type,
                                             @RequestParam(value = "document", required = false)
                                             MultipartFile document) {
        return new ApplicationMessageResponse("Document uploaded successfully",
                service.upload(id, user, type, document));
    }

    @Operation(summary = "Run OCR and AI analysis again on a stored document (owner, or the reviewer of "
            + "the current stage), for example after an AI provider error")
    @PostMapping("/documents/{type}/analyze")
    public ApplicationMessageResponse reanalyze(@PathVariable String id, @PathVariable String type,
                                                @CurrentUser AuthenticatedUser user) {
        return new ApplicationMessageResponse("Document analysed", service.reanalyze(id, type, user));
    }

    @Operation(summary = "Download a document (owner, or staff whose stage the application has reached)")
    @GetMapping("/documents/{type}")
    public ResponseEntity<Resource> download(@PathVariable String id, @PathVariable String type,
                                             @CurrentUser AuthenticatedUser user) {
        StoredDocument document = service.open(id, type, user);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(document.contentType()))
                .cacheControl(CacheControl.noStore().cachePrivate())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename(document.name(), StandardCharsets.UTF_8).build().toString());
        if (document.size() >= 0) {
            response.contentLength(document.size());
        }
        return response.body(new FileSystemResource(document.path()));
    }
}
