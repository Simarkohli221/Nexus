package com.nexus.document;

import com.nexus.application.ApplicationRepository;
import com.nexus.application.entity.Application;
import com.nexus.application.entity.ApplicationDocument;
import com.nexus.application.entity.ApplicationStatus;
import com.nexus.certificate.CertificateService;
import com.nexus.common.exception.ApiException;
import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.common.web.AuthenticatedUser;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The "document locker": one ZIP with every stored document of an application, plus the
 * certificate once it is approved. Files are streamed from disk into the response; nothing
 * is buffered beyond the copy buffer.
 */
@Slf4j
@Service
public class DocumentArchiveService {

    static final String MISSING_LIST = "missing-documents.txt";

    private final ApplicationRepository applications;
    private final DocumentStorage storage;
    private final CertificateService certificates;
    private final TransactionTemplate readTx;

    public DocumentArchiveService(ApplicationRepository applications, DocumentStorage storage,
                                  CertificateService certificates, PlatformTransactionManager transactionManager) {
        this.applications = applications;
        this.storage = storage;
        this.certificates = certificates;
        this.readTx = new TransactionTemplate(transactionManager);
        this.readTx.setReadOnly(true);
    }

    /**
     * Checks access and collects the entries. Runs before any byte is written, so errors are
     * still ordinary JSON responses.
     */
    public DocumentArchive prepare(String rawId, AuthenticatedUser caller) {
        String id = rawId == null ? "" : rawId.trim().toLowerCase(Locale.ROOT);
        if (!ObjectIdGenerator.isValid(id)) {
            throw ApiException.badRequest("Invalid application id");
        }
        record Snapshot(ApplicationStatus status, List<ApplicationDocument> documents) {
        }
        Snapshot snapshot = readTx.execute(s -> {
            Application application = applications.findById(id)
                    .orElseThrow(() -> ApiException.notFound("Application not found"));
            if (!DocumentService.mayView(application, caller)) {
                throw ApiException.forbidden("Not authorized");
            }
            List<ApplicationDocument> documents = new ArrayList<>(application.getDocuments());
            documents.sort(Comparator.comparing(d -> d.getType().ordinal()));
            return new Snapshot(application.getStatus(), documents);
        });

        ArchiveEntryNames names = new ArchiveEntryNames();
        List<DocumentArchive.FileEntry> files = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (ApplicationDocument document : snapshot.documents()) {
            String key = document.getStorageKey();
            if (key != null && storage.exists(key)) {
                files.add(new DocumentArchive.FileEntry(
                        names.forDocument(document.getType(), document.getName(), document.getContentType()),
                        storage.resolve(key)));
            } else {
                // Legacy Node paths are never opened: only private storage is trusted.
                missing.add(document.getType().value());
                log.warn("ZIP for application {}: {} document has no stored file", id, document.getType().value());
            }
        }
        List<DocumentArchive.BytesEntry> generated = new ArrayList<>();
        if (snapshot.status() == ApplicationStatus.APPROVED) {
            generated.add(new DocumentArchive.BytesEntry(names.fixed("certificate_" + id + ".pdf"),
                    certificates.generate(id, caller)));
        }
        DocumentArchive archive = new DocumentArchive("application_" + id + ".zip", files, generated, missing);
        if (archive.isEmpty()) {
            throw ApiException.notFound("No documents available for this application");
        }
        return archive;
    }

    /** Writes the ZIP. A file that disappeared since {@link #prepare} is listed as missing. */
    public void write(DocumentArchive archive, OutputStream target) throws IOException {
        List<String> missing = new ArrayList<>(archive.missing());
        ZipOutputStream zip = new ZipOutputStream(target, StandardCharsets.UTF_8);
        for (DocumentArchive.FileEntry entry : archive.files()) {
            InputStream in;
            try {
                in = Files.newInputStream(entry.path());
            } catch (NoSuchFileException ex) {
                missing.add(entry.name());
                continue;
            }
            try (in) {
                zip.putNextEntry(new ZipEntry(entry.name()));
                in.transferTo(zip);
                zip.closeEntry();
            }
        }
        for (DocumentArchive.BytesEntry entry : archive.generated()) {
            zip.putNextEntry(new ZipEntry(entry.name()));
            zip.write(entry.content());
            zip.closeEntry();
        }
        if (!missing.isEmpty()) {
            zip.putNextEntry(new ZipEntry(MISSING_LIST));
            zip.write(("These documents are recorded but their files are not available:\n"
                    + String.join("\n", missing) + "\n").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        zip.finish();
        zip.flush();
    }
}
