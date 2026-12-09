package com.nexus.dues;

import com.nexus.common.config.OpenApiConfig;
import com.nexus.common.web.AuthenticatedUser;
import com.nexus.common.web.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** {@code POST /api/csv/upload}: the Node route and multipart field name ("file"). */
@Tag(name = "Dues")
@SecurityRequirement(name = OpenApiConfig.BEARER_SCHEME)
@RestController
@RequestMapping("/csv")
@RequiredArgsConstructor
public class CsvController {

    private final CsvDuesImportService service;

    @Operation(summary = "Import dues from a UTF-8 CSV (lab only). Columns: studentId and/or email, libraryDue, "
            + "labDue, feesDue. All-or-nothing: any invalid row rejects the file with a per-row error list")
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public CsvImportResponse upload(@CurrentUser AuthenticatedUser user,
                                    @RequestParam(value = "file", required = false) MultipartFile file) {
        return service.importDues(user, file);
    }
}
