-- =====================================================================
-- V2: private document storage and per-document OCR/AI analysis.
-- =====================================================================

ALTER TABLE application_documents
    -- Files stored by the Spring backend live in private storage under an opaque key;
    -- url keeps only the legacy Node path (uploads/...) of migrated documents.
    ALTER COLUMN url DROP NOT NULL,
    ADD COLUMN storage_key      VARCHAR(64),
    ADD COLUMN analysis_status  VARCHAR(20)  NOT NULL DEFAULT 'pending',
    ADD COLUMN ai_document_type VARCHAR(100),
    ADD COLUMN ai_summary       TEXT,
    ADD COLUMN ai_issues        JSONB        NOT NULL DEFAULT '[]'::jsonb,
    ADD COLUMN analysis_error   VARCHAR(255),
    ADD COLUMN analyzed_at      TIMESTAMPTZ,
    ADD CONSTRAINT ck_application_documents_storage_key
        CHECK (storage_key IS NULL OR storage_key ~ '^[0-9a-f]{64}$'),
    ADD CONSTRAINT ck_application_documents_file_location
        CHECK (storage_key IS NOT NULL OR url IS NOT NULL),
    ADD CONSTRAINT ck_application_documents_analysis_status
        CHECK (analysis_status IN ('pending', 'completed', 'unreadable', 'failed')),
    ADD CONSTRAINT ck_application_documents_ai_issues_array
        CHECK (jsonb_typeof(ai_issues) = 'array');

CREATE UNIQUE INDEX ux_application_documents_storage_key
    ON application_documents (storage_key)
    WHERE storage_key IS NOT NULL;

COMMENT ON COLUMN application_documents.url IS 'Legacy Node path (uploads/...) of migrated documents; NULL for privately stored files';
COMMENT ON COLUMN application_documents.storage_key IS 'Opaque random key of the file in private storage; never sent to clients';
COMMENT ON COLUMN application_documents.analysis_status IS 'pending | completed | unreadable (no text found) | failed (OCR/AI error; blocks approval until re-analysed)';
COMMENT ON COLUMN application_documents.ai_issues IS 'AI-reported issues of this document (JSON array of strings)';
COMMENT ON COLUMN application_documents.analysis_error IS 'Client-safe reason when analysis_status = failed';
