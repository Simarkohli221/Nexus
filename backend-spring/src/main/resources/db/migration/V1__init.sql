-- =====================================================================
-- NEXUS - initial PostgreSQL schema (migrated from MongoDB collections
-- users, applications, dues; payments is new).
--
-- Identifiers: 24-character lowercase hex strings, compatible with the
-- existing MongoDB ObjectIds so migrated ids, URLs and QR codes stay valid.
-- Amounts: NUMERIC(12,2) in rupees.
-- Timestamps: TIMESTAMPTZ (stored in UTC).
-- =====================================================================

-- ---------------------------------------------------------------------
-- users  (Mongo: users)
-- ---------------------------------------------------------------------
CREATE TABLE users (
    id            CHAR(24)     NOT NULL,
    name          VARCHAR(255) NOT NULL,
    email         VARCHAR(320) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    role          VARCHAR(20)  NOT NULL DEFAULT 'student',
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_users PRIMARY KEY (id),
    CONSTRAINT ck_users_id_format CHECK (id ~ '^[0-9a-f]{24}$'),
    CONSTRAINT ck_users_name_not_blank CHECK (btrim(name) <> ''),
    CONSTRAINT ck_users_email_not_blank CHECK (btrim(email) <> ''),
    CONSTRAINT ck_users_role CHECK (role IN ('student', 'lab', 'hod', 'principal'))
);

-- Emails are unique regardless of case (Mongo index was case-sensitive).
CREATE UNIQUE INDEX ux_users_email_lower ON users (lower(email));
CREATE INDEX ix_users_role ON users (role);

COMMENT ON TABLE users IS 'All accounts. Public registration creates students only; staff are provisioned.';
COMMENT ON COLUMN users.password_hash IS 'bcrypt hash ($2a$/$2b$/$2y$), copied verbatim from MongoDB users.password';

-- ---------------------------------------------------------------------
-- applications  (Mongo: applications, top-level fields + aiAnalysis)
-- ---------------------------------------------------------------------
CREATE TABLE applications (
    id               CHAR(24)     NOT NULL,
    student_id       CHAR(24)     NOT NULL,
    status           VARCHAR(20)  NOT NULL DEFAULT 'pending',
    current_stage    VARCHAR(20)  NOT NULL DEFAULT 'lab',
    ai_document_type VARCHAR(100),
    ai_summary       TEXT,
    last_reminder_at TIMESTAMPTZ,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_applications PRIMARY KEY (id),
    CONSTRAINT ck_applications_id_format CHECK (id ~ '^[0-9a-f]{24}$'),
    CONSTRAINT fk_applications_student FOREIGN KEY (student_id)
        REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT ck_applications_status
        CHECK (status IN ('pending', 'approved', 'rejected', 'blocked')),
    CONSTRAINT ck_applications_stage
        CHECK (current_stage IN ('lab', 'hod', 'principal', 'completed')),
    -- Only the principal's final approval completes an application, and it
    -- always sets status=approved and stage=completed together.
    CONSTRAINT ck_applications_completed_iff_approved
        CHECK ((status = 'approved') = (current_stage = 'completed'))
);

-- Student dashboard: own applications, newest first.
CREATE INDEX ix_applications_student_created ON applications (student_id, created_at DESC);
-- Staff review queues: currentStage = role AND status = pending.
CREATE INDEX ix_applications_stage_status ON applications (current_stage, status);
-- Business rule: at most one active (pending or blocked) application per student.
CREATE UNIQUE INDEX ux_applications_one_active_per_student
    ON applications (student_id)
    WHERE status IN ('pending', 'blocked');

COMMENT ON COLUMN applications.ai_document_type IS 'Mongo aiAnalysis.document_type';
COMMENT ON COLUMN applications.ai_summary IS 'Mongo aiAnalysis.summary';
COMMENT ON COLUMN applications.last_reminder_at IS 'Last pending-application reminder email (new; limits reminders)';

-- ---------------------------------------------------------------------
-- application_documents  (Mongo: applications.documents[])
-- ---------------------------------------------------------------------
CREATE TABLE application_documents (
    application_id CHAR(24)      NOT NULL,
    type           VARCHAR(20)   NOT NULL,
    name           VARCHAR(255)  NOT NULL,
    url            VARCHAR(1024) NOT NULL,
    content_type   VARCHAR(100),
    size_bytes     BIGINT,
    uploaded_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),

    -- One document per type per application (id, library, lab).
    CONSTRAINT pk_application_documents PRIMARY KEY (application_id, type),
    CONSTRAINT fk_application_documents_application FOREIGN KEY (application_id)
        REFERENCES applications (id) ON DELETE CASCADE,
    CONSTRAINT ck_application_documents_type CHECK (type IN ('id', 'library', 'lab')),
    CONSTRAINT ck_application_documents_size CHECK (size_bytes IS NULL OR size_bytes >= 0)
);

COMMENT ON COLUMN application_documents.name IS 'Original file name shown to users';
COMMENT ON COLUMN application_documents.url IS 'Stored relative path, e.g. uploads/1777044432591-Lab Cleared.pdf';

-- ---------------------------------------------------------------------
-- application_timeline  (Mongo: applications.timeline[])
-- ---------------------------------------------------------------------
CREATE TABLE application_timeline (
    id             CHAR(24)    NOT NULL,
    application_id CHAR(24)    NOT NULL,
    role           VARCHAR(20) NOT NULL,
    action         VARCHAR(50) NOT NULL,
    comment        TEXT,
    occurred_at    TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT pk_application_timeline PRIMARY KEY (id),
    CONSTRAINT ck_application_timeline_id_format CHECK (id ~ '^[0-9a-f]{24}$'),
    CONSTRAINT fk_application_timeline_application FOREIGN KEY (application_id)
        REFERENCES applications (id) ON DELETE CASCADE,
    CONSTRAINT ck_application_timeline_role
        CHECK (role IN ('student', 'lab', 'hod', 'principal', 'system'))
);

CREATE INDEX ix_application_timeline_application ON application_timeline (application_id, occurred_at);

COMMENT ON COLUMN application_timeline.action IS 'created | approved | rejected | auto-rejected (free text in Mongo)';
COMMENT ON COLUMN application_timeline.occurred_at IS 'Mongo timeline[].date';

-- ---------------------------------------------------------------------
-- application_ai_issues  (Mongo: applications.aiAnalysis.issues[])
-- ---------------------------------------------------------------------
CREATE TABLE application_ai_issues (
    application_id CHAR(24) NOT NULL,
    position       INTEGER  NOT NULL,
    issue          TEXT     NOT NULL,

    CONSTRAINT pk_application_ai_issues PRIMARY KEY (application_id, position),
    CONSTRAINT fk_application_ai_issues_application FOREIGN KEY (application_id)
        REFERENCES applications (id) ON DELETE CASCADE,
    CONSTRAINT ck_application_ai_issues_position CHECK (position >= 0)
);

-- ---------------------------------------------------------------------
-- dues  (Mongo: dues)
-- ---------------------------------------------------------------------
CREATE TABLE dues (
    id          CHAR(24)      NOT NULL,
    student_id  CHAR(24)      NOT NULL,
    library_due NUMERIC(12,2) NOT NULL DEFAULT 0,
    lab_due     NUMERIC(12,2) NOT NULL DEFAULT 0,
    fees_due    NUMERIC(12,2) NOT NULL DEFAULT 0,
    status      VARCHAR(20)   NOT NULL DEFAULT 'pending',
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),

    CONSTRAINT pk_dues PRIMARY KEY (id),
    CONSTRAINT ck_dues_id_format CHECK (id ~ '^[0-9a-f]{24}$'),
    CONSTRAINT uq_dues_student UNIQUE (student_id),
    CONSTRAINT fk_dues_student FOREIGN KEY (student_id)
        REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT ck_dues_amounts_non_negative
        CHECK (library_due >= 0 AND lab_due >= 0 AND fees_due >= 0),
    CONSTRAINT ck_dues_status CHECK (status IN ('pending', 'cleared')),
    -- "cleared" is only valid when nothing is owed.
    CONSTRAINT ck_dues_cleared_means_zero
        CHECK (status <> 'cleared' OR (library_due = 0 AND lab_due = 0 AND fees_due = 0))
);

-- ---------------------------------------------------------------------
-- payments  (new: Razorpay orders, so a payment is tied to its student)
-- ---------------------------------------------------------------------
CREATE TABLE payments (
    id                  CHAR(24)      NOT NULL,
    student_id          CHAR(24)      NOT NULL,
    razorpay_order_id   VARCHAR(64)   NOT NULL,
    razorpay_payment_id VARCHAR(64),
    amount              NUMERIC(12,2) NOT NULL,
    currency            CHAR(3)       NOT NULL DEFAULT 'INR',
    receipt             VARCHAR(64),
    status              VARCHAR(20)   NOT NULL DEFAULT 'created',
    paid_at             TIMESTAMPTZ,
    created_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),

    CONSTRAINT pk_payments PRIMARY KEY (id),
    CONSTRAINT ck_payments_id_format CHECK (id ~ '^[0-9a-f]{24}$'),
    CONSTRAINT fk_payments_student FOREIGN KEY (student_id)
        REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT uq_payments_order UNIQUE (razorpay_order_id),
    CONSTRAINT uq_payments_payment UNIQUE (razorpay_payment_id),
    CONSTRAINT ck_payments_amount_positive CHECK (amount > 0),
    CONSTRAINT ck_payments_status CHECK (status IN ('created', 'paid', 'failed')),
    CONSTRAINT ck_payments_paid_complete
        CHECK (status <> 'paid' OR (razorpay_payment_id IS NOT NULL AND paid_at IS NOT NULL))
);

CREATE INDEX ix_payments_student_created ON payments (student_id, created_at DESC);
