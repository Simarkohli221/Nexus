package com.nexus.document;

import com.nexus.application.ApplicationRepository;
import com.nexus.application.dto.ApplicationResponse;
import com.nexus.application.entity.Application;
import com.nexus.application.entity.ApplicationDocument;
import com.nexus.application.entity.ApplicationStage;
import com.nexus.application.entity.ApplicationStatus;
import com.nexus.application.entity.DocumentAnalysis;
import com.nexus.application.entity.DocumentType;
import com.nexus.application.mapper.ApplicationMapper;
import com.nexus.common.exception.ApiException;
import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.common.web.AuthenticatedUser;
import com.nexus.user.Role;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.time.Clock;
import java.util.Locale;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * Document upload, re-analysis and download.
 *
 * <p>An upload runs in three steps so no transaction or row lock is held during OCR and
 * the AI call: (1) checks in a short read-only transaction, (2) store the file and analyse
 * it outside any transaction, (3) re-check and save the metadata in a transaction that
 * locks the application row. If step 3 fails the new file is deleted; the file a
 * replacement supersedes is deleted only after the commit.
 */
@Slf4j
@Service
public class DocumentService {

    private static final int MAX_NAME_CHARS = 255;

    private final ApplicationRepository applications;
    private final DocumentStorage storage;
    private final DocumentAnalyzer analyzer;
    private final DocumentProperties properties;
    private final Clock clock;
    private final TransactionTemplate readTx;
    private final TransactionTemplate writeTx;

    public DocumentService(ApplicationRepository applications, DocumentStorage storage, DocumentAnalyzer analyzer,
                           DocumentProperties properties, Clock clock, PlatformTransactionManager transactionManager) {
        this.applications = applications;
        this.storage = storage;
        this.analyzer = analyzer;
        this.properties = properties;
        this.clock = clock;
        this.readTx = new TransactionTemplate(transactionManager);
        this.readTx.setReadOnly(true);
        this.writeTx = new TransactionTemplate(transactionManager);
    }

    // --- upload -------------------------------------------------------------------------

    public ApplicationResponse upload(String rawId, AuthenticatedUser caller, String rawType, MultipartFile file) {
        if (caller.role() != Role.STUDENT) {
            throw ApiException.forbidden("Only students can upload documents");
        }
        String id = applicationId(rawId);
        readTx.executeWithoutResult(s -> {
            Application application = applications.findById(id)
                    .orElseThrow(() -> ApiException.notFound("Application not found"));
            assertOwner(application, caller);
            assertDocumentsChangeable(application);
        });
        DocumentType type = documentType(rawType);
        DocumentFileType fileType = validateFile(file);
        String name = displayName(file.getOriginalFilename(), type, fileType);
        long size = file.getSize();

        String key;
        try (InputStream content = file.getInputStream()) {
            key = storage.store(content);
        } catch (IOException ex) {
            log.error("Could not store uploaded document", ex);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store the document");
        }

        try {
            DocumentAnalysis analysis;
            try {
                analysis = analyzer.analyze(storage.resolve(key), fileType);
            } catch (UnprocessableDocumentException ex) {
                throw ApiException.badRequest(ex.getMessage());
            }
            String[] replacedKey = new String[1];
            ApplicationResponse response = writeTx.execute(s -> {
                Application application = applications.findByIdForUpdate(id)
                        .orElseThrow(() -> ApiException.notFound("Application not found"));
                // The application may have changed while the file was being analysed.
                assertOwner(application, caller);
                assertDocumentsChangeable(application);
                Optional<String> replaced = application.storeDocument(type, name, key, fileType.contentType(), size,
                        clock.instant(), analysis);
                replacedKey[0] = replaced.orElse(null);
                applications.flush();
                return ApplicationMapper.toResponse(application);
            });
            storage.deleteQuietly(replacedKey[0]);
            log.info("Document {} uploaded to application {} (analysis {})", type.value(), id,
                    analysis.status().value());
            return response;
        } catch (RuntimeException ex) {
            storage.deleteQuietly(key);
            throw ex;
        }
    }

    // --- re-analysis --------------------------------------------------------------------

    /** Runs OCR + AI again on a stored document, for example after a provider outage. */
    public ApplicationResponse reanalyze(String rawId, String rawType, AuthenticatedUser caller) {
        String id = applicationId(rawId);
        DocumentType type = documentType(rawType);
        ApplicationDocument snapshot = readTx.execute(s -> {
            Application application = applications.findById(id)
                    .orElseThrow(() -> ApiException.notFound("Application not found"));
            assertMayReanalyze(application, caller);
            return storedDocument(application, type);
        });
        String key = snapshot.getStorageKey();
        DocumentFileType fileType = DocumentFileType.fromContentType(snapshot.getContentType())
                .orElseThrow(() -> ApiException.badRequest("Unsupported stored document type"));

        DocumentAnalysis analysis;
        try {
            analysis = analyzer.analyze(storage.resolve(key), fileType);
        } catch (UnprocessableDocumentException ex) {
            analysis = DocumentAnalysis.failed("File could not be read", clock.instant());
        }
        DocumentAnalysis result = analysis;
        return writeTx.execute(s -> {
            Application application = applications.findByIdForUpdate(id)
                    .orElseThrow(() -> ApiException.notFound("Application not found"));
            assertMayReanalyze(application, caller);
            if (!key.equals(storedDocument(application, type).getStorageKey())) {
                throw ApiException.conflict("The document was replaced during analysis; try again");
            }
            application.recordDocumentAnalysis(type, result);
            applications.flush();
            log.info("Document {} of application {} re-analysed (analysis {})", type.value(), id,
                    result.status().value());
            return ApplicationMapper.toResponse(application);
        });
    }

    // --- download -----------------------------------------------------------------------

    public StoredDocument open(String rawId, String rawType, AuthenticatedUser caller) {
        String id = applicationId(rawId);
        DocumentType type = documentType(rawType);
        StoredDocument document = readTx.execute(s -> {
            Application application = applications.findById(id)
                    .orElseThrow(() -> ApiException.notFound("Application not found"));
            if (!mayView(application, caller)) {
                throw ApiException.forbidden("Not authorized");
            }
            ApplicationDocument stored = storedDocument(application, type);
            return new StoredDocument(stored.getName(), stored.getContentType(),
                    stored.getSizeBytes() == null ? -1 : stored.getSizeBytes(), storage.resolve(stored.getStorageKey()));
        });
        if (!Files.isRegularFile(document.path())) {
            log.warn("Stored file missing for {} document of application {}", type.value(), id);
            throw ApiException.notFound("Document file not found");
        }
        return document;
    }

    // --- rules --------------------------------------------------------------------------

    /** Students: their own applications. Staff: applications that have reached their stage. */
    static boolean mayView(Application application, AuthenticatedUser caller) {
        if (caller.role() == Role.STUDENT) {
            return application.getStudentId().equals(caller.id());
        }
        return ApplicationStage.reviewedBy(caller.role())
                .map(stage -> stage.ordinal() <= application.getCurrentStage().ordinal())
                .orElse(false);
    }

    private static void assertOwner(Application application, AuthenticatedUser caller) {
        if (!application.getStudentId().equals(caller.id())) {
            throw ApiException.forbidden("Not authorized");
        }
    }

    /**
     * Documents may be added or replaced only while the application is active and still at
     * the lab stage: later approvals were based on the documents as they were.
     */
    private static void assertDocumentsChangeable(Application application) {
        if (!application.getStatus().isActive()) {
            throw ApiException.badRequest("Cannot upload documents after application is finalized");
        }
        if (application.getCurrentStage() != ApplicationStage.LAB) {
            throw ApiException.badRequest("Documents cannot be changed after lab approval");
        }
    }

    private static void assertMayReanalyze(Application application, AuthenticatedUser caller) {
        boolean owner = caller.role() == Role.STUDENT && application.getStudentId().equals(caller.id());
        boolean reviewer = application.getCurrentStage().reviewer().filter(r -> r == caller.role()).isPresent();
        if (!owner && !reviewer) {
            throw ApiException.forbidden("Not authorized");
        }
        if (application.getStatus() != ApplicationStatus.PENDING && application.getStatus() != ApplicationStatus.BLOCKED) {
            throw ApiException.badRequest("Cannot analyse documents after application is finalized");
        }
    }

    private static ApplicationDocument storedDocument(Application application, DocumentType type) {
        return application.findDocument(type)
                .filter(ApplicationDocument::hasStoredFile)
                .orElseThrow(() -> ApiException.notFound("Document not found"));
    }

    // --- input validation ---------------------------------------------------------------

    private static String applicationId(String rawId) {
        String id = rawId == null ? "" : rawId.trim().toLowerCase(Locale.ROOT);
        if (!ObjectIdGenerator.isValid(id)) {
            throw ApiException.badRequest("Invalid application id");
        }
        return id;
    }

    private static DocumentType documentType(String rawType) {
        return DocumentType.fromValue(rawType == null ? null : rawType.trim())
                .orElseThrow(() -> ApiException.badRequest("Invalid document type"));
    }

    private DocumentFileType validateFile(MultipartFile file) {
        if (file == null) {
            throw ApiException.badRequest("No file uploaded");
        }
        if (file.isEmpty()) {
            throw ApiException.badRequest("Uploaded file is empty");
        }
        if (file.getSize() > properties.maxFileSize().toBytes()) {
            throw ApiException.badRequest("File too large");
        }
        byte[] head = new byte[DocumentFileType.SNIFF_LENGTH];
        int read;
        try (InputStream in = file.getInputStream()) {
            read = in.readNBytes(head, 0, head.length);
        } catch (IOException ex) {
            throw ApiException.badRequest("File is corrupted or could not be read");
        }
        byte[] actual = read == head.length ? head : java.util.Arrays.copyOf(head, read);
        DocumentFileType type = DocumentFileType.sniff(actual)
                .orElseThrow(() -> ApiException.badRequest("Only PDF/JPEG/PNG files allowed"));
        String declared = file.getContentType();
        if (declared != null) {
            String normalized = declared.toLowerCase(Locale.ROOT).split(";")[0].trim();
            if ("image/jpg".equals(normalized)) {
                normalized = "image/jpeg";
            }
            boolean generic = normalized.isEmpty() || "application/octet-stream".equals(normalized);
            if (!generic && !normalized.equals(type.contentType())) {
                throw ApiException.badRequest("File content does not match its type");
            }
        }
        return type;
    }

    /** The original name without any path, control characters or excess length. */
    static String displayName(String original, DocumentType type, DocumentFileType fileType) {
        String name = original == null ? "" : original;
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        name = name.replaceAll("[\\p{Cntrl}]", "").strip();
        if (name.isEmpty() || name.equals(".") || name.equals("..")) {
            name = type.value() + "." + fileType.extension();
        }
        return name.length() <= MAX_NAME_CHARS ? name : name.substring(name.length() - MAX_NAME_CHARS);
    }
}
