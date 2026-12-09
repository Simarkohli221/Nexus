# Nexus

**Nexus** is a graduation clearance management platform. It replaces the paper "no-dues" form that final-year students carry from office to office with a single online workflow: the student applies once, uploads the required documents, settles any outstanding dues online, and the application moves through the Lab In-charge, the Head of Department (HOD) and the Principal. Once the Principal approves, the student downloads a PDF clearance certificate with a QR code that anyone can scan to confirm it is genuine.

## Contents

- [The problem](#the-problem)
- [Key features](#key-features)
- [Architecture](#architecture)
- [Clearance workflow](#clearance-workflow)
- [Technology stack](#technology-stack)
- [Project structure](#project-structure)
- [Database design](#database-design)
- [API overview](#api-overview)
- [Local setup (Windows)](#local-setup-windows)
- [OCR setup](#ocr-setup)
- [Environment variables](#environment-variables)
- [Testing](#testing)
- [Screenshots](#screenshots)
- [Security considerations](#security-considerations)
- [Project status and future improvements](#project-status-and-future-improvements)

## The problem

In many colleges, graduation clearance is still a manual process. A student has to visit each department, collect signatures, prove that library fines, lab dues and fees are paid, and wait while files move between desks. Staff have no shared view of who is waiting where, and a paper certificate is easy to forge and hard to verify.

Nexus is built for colleges and universities that want to run this process online:

| User | What they do in Nexus |
|---|---|
| **Student** | Registers, applies, uploads documents, pays dues, tracks progress, downloads the certificate and a ZIP of their documents |
| **Lab In-charge** | Reviews applications at the first stage, sets dues individually or imports them from CSV |
| **HOD** | Reviews applications approved by the lab |
| **Principal** | Gives the final approval that issues the certificate |
| **Anyone (public)** | Verifies a certificate by scanning its QR code |

What makes it useful:

- one place where every application, its stage and its history are visible;
- documents are read automatically (OCR) and checked by an AI model, so reviewers see problems such as an unpaid fine before approving;
- approval is blocked while dues are outstanding, and dues can be paid online through Razorpay;
- the certificate is generated on approval and can be verified publicly without exposing the student's personal details.

## Key features

| Feature | Implementation |
|---|---|
| Registration and login | Students self-register; passwords are bcrypt-hashed; sessions use signed JWTs valid for one day. Failed logins are rate-limited per account and per client. |
| Role-based access | Four roles: `student`, `lab`, `hod`, `principal`. Staff accounts cannot be self-registered; they are created with a command-line provisioning script. |
| Clearance applications | A student has at most one active application. Every action is recorded in a timeline. |
| Document uploads | Three required documents (ID card, library receipt, lab manual) as PDF, JPG or PNG up to 5 MB. Files are stored privately under content-addressed names and are only downloadable by authorised users through the API. |
| OCR | Text is extracted with **Apache PDFBox** for text PDFs and **Tess4J** (Tesseract) for images and scanned PDFs. |
| AI document analysis | The extracted text is sent to an **OpenRouter** model, which classifies the document and lists issues. Analysis status (`pending`, `completed`, `unreadable`, `failed`) is shown per document, and failed analyses can be retried. |
| Multi-stage approval | Lab → HOD → Principal. Each stage can approve (with an optional comment) or reject (with a reason). |
| Critical-issue detection | Before approval, AI-reported issues are scanned for critical keywords (for example *fake*, *invalid*, *mismatch*, *outstanding*, *fine*). If one is found, the application is rejected automatically and the student is told why. |
| Approval gates | Approval is refused until all documents are uploaded, their analysis has settled, and the student has no outstanding dues. |
| Dues management | Library, lab and fee dues per student. The Lab In-charge can set them directly or import them from a CSV file (`studentId` and/or `email`, `libraryDue`, `labDue`, `feesDue`). |
| Razorpay payments | Orders are created server-side for the exact outstanding amount; the checkout signature is verified and the payment is confirmed with Razorpay before dues are cleared. Signed Razorpay webhooks are processed idempotently and handle refunds. A mock payment mode exists for local development only. |
| PDF certificates | Generated with OpenPDF on demand once the application is fully approved. |
| QR verification | The certificate carries a QR code (ZXing) linking to the public `/verify/:id` page, which shows the result with masked personal data. |
| ZIP document locker | Students can download their uploaded documents as one ZIP file; once the application is approved, the ZIP also contains the certificate. The dashboard offers it after final approval. |
| Email notifications | Emails on registration, submission, each stage approval, rejection and final clearance (Spring Mail over SMTP). |
| Scheduled reminders | A daily job reminds students whose application has been idle for a configurable time. A second job removes orphaned stored files. |

## Architecture

```mermaid
flowchart LR
    subgraph Client
        UI["React SPA<br/>(Vite, Tailwind CSS)"]
        V["Public verify page<br/>/verify/:id"]
    end

    subgraph API["Spring Boot REST API (/api)"]
        AUTH["Custom JWT authentication<br/>+ role-based authorization"]
        APP["Applications and<br/>approval workflow"]
        DOC["Documents"]
        DUES["Dues and CSV import"]
        PAY["Payments and webhooks"]
        CERT["Certificates, QR,<br/>ZIP locker"]
        NOTIF["Notifications and<br/>scheduled reminders"]
    end

    DB[("PostgreSQL<br/>(Flyway migrations)")]
    FS[["Private document storage<br/>(local file system)"]]
    OCR["OCR<br/>PDFBox + Tess4J"]
    AI["OpenRouter<br/>AI analysis"]
    RZP["Razorpay"]
    SMTP["SMTP server"]

    UI -- "HTTPS + Bearer JWT" --> AUTH
    V -- "public" --> CERT
    AUTH --> APP & DOC & DUES & PAY & CERT
    APP & DUES & PAY --> DB
    DOC --> FS
    DOC --> OCR --> AI
    DOC --> DB
    PAY -- "orders, payment lookup" --> RZP
    RZP -- "signed webhooks" --> PAY
    CERT --> DB
    CERT --> FS
    APP -. "events" .-> NOTIF
    NOTIF --> SMTP
```

The React application talks only to the Spring Boot API. Every request except registration, login, health and certificate verification carries a JWT in the `Authorization` header; an interceptor validates it and controllers check the caller's role. Uploaded files are never served as static content.

## Clearance workflow

```mermaid
flowchart TD
    S["Student creates application<br/>and uploads 3 documents"] --> A["OCR + AI analysis<br/>of each document"]
    A --> L{"Lab In-charge"}
    L -- "approve" --> H{"HOD"}
    H -- "approve" --> P{"Principal"}
    P -- "approve" --> C["Application approved<br/>Certificate + QR + ZIP available"]
    C --> Q["Public QR verification"]

    L -- "reject (reason)" --> R["Application rejected"]
    H -- "reject (reason)" --> R
    P -- "reject (reason)" --> R

    G["Approval gates at every stage:<br/>documents present, analysis settled,<br/>no outstanding dues"] -.-> L & H & P
    X["Critical AI issue found<br/>at approval time"] -- "automatic rejection" --> R

    R -- "student sees the reason and<br/>starts a new application" --> S

    D["Outstanding dues"] -- "student pays via Razorpay" --> D2["Dues cleared"]
    D2 -.-> G
```

- A rejection can happen at any stage; the application keeps the stage where it was rejected, so the history shows who rejected it and why.
- Resubmission means creating a **new** application, which starts again at the Lab stage. The rejected application remains in the history.
- If approval is attempted while dues are outstanding, the request is refused with "Clear pending dues before approval"; the application is not rejected.

## Technology stack

| Area | Technologies |
|---|---|
| **Frontend** | React 18, React Router 6, Vite 5, Tailwind CSS 3, Axios, lucide-react, react-hot-toast |
| **Backend** | Java 21, Spring Boot 3.5 (Web MVC, Data JPA / Hibernate, Validation, Mail, Scheduling), JJWT, bcrypt (`at.favre.lib`), Apache Commons CSV, springdoc-openapi (Swagger UI in the dev profile), Lombok |
| **Database** | PostgreSQL, Flyway migrations, HikariCP |
| **AI and OCR** | Tess4J (Tesseract, `eng.traineddata`), Apache PDFBox, OpenRouter (OpenAI-compatible chat completions API) |
| **Documents** | OpenPDF (certificate PDFs), ZXing (QR codes) |
| **Payments** | Razorpay Orders and Payments REST APIs, Razorpay Checkout (browser), HMAC-SHA256 signature verification |
| **Testing and tooling** | JUnit 5, Spring Boot Test, MockMvc, AssertJ, Vitest, Testing Library, jsdom, node-postgres (`pg`, for E2E test setup and cleanup), Maven Wrapper, npm, PowerShell scripts |

## Project structure

```
.
├── backend-spring/                  Spring Boot backend
│   ├── pom.xml, mvnw, mvnw.cmd      Maven build and wrapper
│   ├── .env.example                 Template for local configuration (copy to .env)
│   ├── scripts/
│   │   ├── use-jdk21.ps1            Points the current PowerShell session at a suitable JDK 21
│   │   ├── setup-local-db.ps1       Creates the nexus_app role and nexus / nexus_test databases
│   │   ├── provision-staff.ps1      Creates a lab, hod or principal account
│   │   └── seed-dev.ps1             Seeds development sample data
│   └── src/
│       ├── main/java/com/nexus/
│       │   ├── auth/                Registration, login, JWT, password hashing, rate limiting
│       │   ├── user/                Users and staff provisioning
│       │   ├── application/         Applications, approval workflow, critical-issue detection
│       │   ├── document/            Uploads, private storage, OCR, analysis, ZIP locker
│       │   ├── ai/                  OpenRouter client
│       │   ├── dues/                Dues and CSV import
│       │   ├── payment/             Razorpay orders, verification, webhooks, refunds
│       │   ├── certificate/         Certificate PDF, QR codes, public verification
│       │   ├── notification/        Email notifications and scheduled reminders
│       │   ├── devdata/             Development data seeder (dev profile only)
│       │   └── common/              Configuration, errors, ID generation, auth interceptor
│       ├── main/resources/
│       │   ├── application*.yml     Shared, dev and prod configuration
│       │   └── db/migration/        Flyway migrations V1–V4
│       └── test/java/com/nexus/     Unit, integration and end-to-end tests
├── frontend/                        React single-page application
│   ├── src/
│   │   ├── services/api.js          The only place that calls the backend
│   │   ├── context/AuthContext.jsx  Session state, login, logout, session expiry
│   │   ├── pages/                   Login, Register, VerifyCertificate and one dashboard per role
│   │   ├── components/              Document upload, review table, status heatmap, layout
│   │   └── test/                    Component test helpers
│   └── e2e/                         Full-stack end-to-end tests against the real backend
└── Dues.csv                         Sample file for the Lab In-charge CSV dues import
```

The runtime consists of the Spring Boot backend and PostgreSQL. Node.js is used only as development and build tooling for the React frontend (Vite, Vitest).

## Database design

The schema is created by Flyway migrations in `backend-spring/src/main/resources/db/migration`. Hibernate only validates it (`ddl-auto: validate`). Primary keys are 24-character hexadecimal identifiers, compatible with the IDs used by the original backend.

```mermaid
erDiagram
    users ||--o{ applications : "submits"
    users ||--o| dues : "owes"
    users ||--o{ payments : "makes"
    applications ||--o{ application_documents : "has"
    applications ||--o{ application_timeline : "records"
    applications ||--o{ application_ai_issues : "lists"

    users {
        char24 id PK
        string name
        string email "unique, case-insensitive"
        string password_hash
        string role "student | lab | hod | principal"
    }
    applications {
        char24 id PK
        char24 student_id FK
        string status "pending | approved | rejected | blocked"
        string current_stage "lab | hod | principal | completed"
        text ai_summary
        timestamptz last_reminder_at
    }
    application_documents {
        char24 application_id FK
        string type "id | library | lab"
        string storage_key "SHA-256, private file"
        string analysis_status "pending | completed | unreadable | failed"
        jsonb ai_issues
    }
    application_timeline {
        char24 id PK
        char24 application_id FK
        string role
        string action
        text comment
    }
    application_ai_issues {
        char24 application_id FK
        int position
        text issue
    }
    dues {
        char24 id PK
        char24 student_id FK "unique"
        numeric library_due
        numeric lab_due
        numeric fees_due
        string status "pending | cleared"
    }
    payments {
        char24 id PK
        char24 student_id FK
        string razorpay_order_id "unique"
        string razorpay_payment_id "unique"
        numeric amount "= library + lab + fees amounts"
        string provider "razorpay | mock"
        string status "created | paid | failed | refunded"
    }
    payment_webhook_events {
        char24 id PK
        string event_id "unique"
        string event_type
        string status "processing | processed | ignored | failed"
    }
```

Integrity rules enforced in the database include:

- one email per account, ignoring letter case;
- at most one active application per student (partial unique index);
- `approved` if and only if the stage is `completed`;
- non-negative dues, and `cleared` only when all dues are zero;
- unique Razorpay order and payment IDs, and payment amounts equal to the sum of their breakdown;
- unique webhook event IDs, so a redelivered webhook is processed once.

| Migration | Purpose |
|---|---|
| `V1__init.sql` | Users, applications, documents, timeline, AI issues, dues, payments |
| `V2__document_storage_and_analysis.sql` | Private storage keys and per-document analysis |
| `V3__payment_breakdown.sql` | Per-category payment amounts and payment provider |
| `V4__payment_refunds_and_webhook_events.sql` | Refunds and webhook event log |

## API overview

All endpoints are served under `http://localhost:5000/api`. In the dev profile, interactive documentation is available at `http://localhost:5000/api/swagger-ui.html`.

| Group | Endpoints | Access |
|---|---|---|
| Health | `GET /health` | Public |
| Authentication | `POST /auth/register`, `POST /auth/login`, `GET /auth/me`, `POST /auth/logout` | Register and login are public |
| Applications | `POST /applications`, `GET /applications`, `PUT /applications/{id}/approve`, `PUT /applications/{id}/reject` | Students create and list their own; each staff role lists and acts on its stage |
| Documents | `POST /applications/{id}/upload`, `GET /applications/{id}/documents/{type}`, `POST /applications/{id}/documents/{type}/analyze` | Upload and re-analysis: owning student. Download: owning student or staff |
| Dues | `GET /dues/{studentId}`, `POST /dues` | Students read their own, staff read any; only the Lab In-charge sets dues |
| CSV import | `POST /csv/upload` | Lab In-charge |
| Payments | `POST /payment/create-order`, `POST /payment/verify` | Students |
| Webhooks | `POST /payment/webhook` | Razorpay (signature verified) |
| Certificates and ZIP | `GET /certificate/{id}`, `GET /zip/{id}` | Owning student or staff; the certificate only for approved applications |
| Verification | `GET /verify/{id}` | Public, masked data |

Errors are returned as JSON with a `message` field.

## Local setup (Windows)

### Prerequisites

| Tool | Version used | Notes |
|---|---|---|
| JDK | **Temurin 21.0.13.1** | See [OCR setup](#ocr-setup) for why the build matters |
| PostgreSQL | 18 (default `psql` path in the setup script) | Any recent version should work; pass `-PsqlPath` for another install |
| Node.js | 22.x | Frontend tooling only (Vite, Vitest, npm); not needed to run the backend |
| Git | any | |

Maven does not need to be installed: the repository includes the Maven Wrapper (`mvnw.cmd`).

### 1. Select JDK 21 for the session

All backend commands below run in **PowerShell** from the `backend-spring` folder.

```powershell
cd backend-spring
. .\scripts\use-jdk21.ps1
```

The script is dot-sourced (note the leading `. `). It sets `JAVA_HOME` and `PATH` for the current PowerShell session only; nothing system-wide is changed. By default it picks the newest `jdk-21*` folder under `%USERPROFILE%\.jdks`. To use another location:

```powershell
. .\scripts\use-jdk21.ps1 -JdkHome 'D:\java\jdk-21.0.13.1+2'
```

### 2. Create the databases

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\setup-local-db.ps1
```

The script prompts for the PostgreSQL administrator password (hidden, never stored) and then:

- creates the login role `nexus_app` without superuser rights;
- creates the databases `nexus` (development) and `nexus_test` (tests);
- writes a generated password for `nexus_app` to `backend-spring\.env`, which is gitignored.

It stops without changing anything if the role, either database, or `.env` already exists.

### 3. Configure the backend

The dev profile reads `backend-spring\.env` automatically; real environment variables take precedence. Use `.env.example` as the reference and add at least a JWT secret:

```powershell
# Generates a random 48-byte secret and appends it to .env without printing it
$bytes = New-Object byte[] 48; [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
Add-Content .env ("NEXUS_JWT_SECRET=" + [Convert]::ToBase64String($bytes))
```

Optional, for local development without real Razorpay keys:

```
NEXUS_PAYMENTS_MOCK_ENABLED=true
```

Mock payments are refused at startup unless `dev` is the only active profile. Add OpenRouter, Razorpay test keys and SMTP settings when you want those features; see [Environment variables](#environment-variables).

### 4. Configure the frontend

Create `frontend\.env`:

```
VITE_API_URL=http://localhost:5000/api
```

This is also the default when the variable is not set.

### 5. Build and migrate

```powershell
.\mvnw.cmd -DskipTests package
```

Flyway applies the migrations automatically each time the backend starts, so there is no separate migration command.

### 6. Seed development data (optional)

```powershell
.\scripts\seed-dev.ps1
```

This runs the built jar once in seeding mode and creates:

- staff accounts `lab@nexus.dev`, `hod@nexus.dev` and `principal@nexus.dev`;
- seven students `student.<name>@nexus.dev` whose applications cover every workflow state: not started, no documents, at Lab, at HOD, at Principal, approved, and rejected;
- dues for one student, so online payment can be tried.

All seeded accounts share one password. If `NEXUS_DEV_SEED_PASSWORD` is not set, a random password is generated and saved to `backend-spring\.env.devseed` (gitignored), never printed. Re-running the script never modifies existing accounts.

To create a real staff account instead:

```powershell
.\scripts\provision-staff.ps1 -Email lab@college.edu -Name "Lab In-charge" -Role lab
```

The password is prompted for twice with hidden input.

### 7. Start the backend

From `backend-spring`, with JDK 21 selected:

```powershell
.\mvnw.cmd spring-boot:run
```

or run the built jar:

```powershell
java -jar target\nexus-backend-0.1.0-SNAPSHOT.jar
```

The API starts on `http://localhost:5000/api`. Check it with `http://localhost:5000/api/health`.

> Start the backend from the `backend-spring` folder. The default paths for `.env`, `./tessdata` and `./storage/documents` are relative to the working directory.

### 8. Start the frontend

In a second terminal:

```powershell
cd frontend
npm install
npm run dev
```

Open `http://localhost:5173`. Register a student account, or sign in with a seeded account.

## OCR setup

OCR runs inside the JVM through Tess4J. The Tesseract command-line tool does not need to be installed, but two things must be in place.

**1. A suitable JDK build.** Tess4J's bundled Tesseract library needs the Microsoft C++ runtime 14.40 or newer. A JDK ships its own `bin\msvcp140.dll`, which is the copy the JVM loads, so an older JDK build makes OCR crash. The project is built and tested with **Temurin 21.0.13.1**. `scripts\use-jdk21.ps1` checks the JDK's runtime version and refuses a JDK whose runtime is older than 14.40.

**2. English language data (`eng.traineddata`).** Download `eng.traineddata` from the official Tesseract repository ([tesseract-ocr/tessdata](https://github.com/tesseract-ocr/tessdata)) and place it in a folder, for example:

```
backend-spring\tessdata\eng.traineddata
```

The backend looks in `NEXUS_TESSDATA_PATH`, which defaults to `./tessdata`, relative to the **working directory**. Either start the backend from `backend-spring` (as above), or set an absolute path in `backend-spring\.env`:

```
NEXUS_TESSDATA_PATH=C:\path\to\backend-spring\tessdata
```

`tessdata/` and `*.traineddata` are gitignored.

At startup the backend runs an OCR self-check and logs a warning if the language data cannot be found or OCR fails. When that happens, image and scanned-PDF analyses are marked `failed`, which blocks approval until they are retried. Text-based PDFs are still read through PDFBox.

## Environment variables

Configuration comes from environment variables, or from `backend-spring\.env` in the dev profile. **Never commit real values.** The complete list with defaults is in [`backend-spring/.env.example`](backend-spring/.env.example).

### Backend: required

| Variable | Description | Example |
|---|---|---|
| `NEXUS_DB_URL` | JDBC URL of the database | `jdbc:postgresql://localhost:5432/nexus` |
| `NEXUS_DB_USERNAME` | Database user | `nexus_app` |
| `NEXUS_DB_PASSWORD` | Database password | `<database-password>` |
| `NEXUS_JWT_SECRET` | HS256 signing key, at least 32 bytes; startup fails without it | `<random-secret>` |

### Backend: optional

| Variable | Description | Default / example |
|---|---|---|
| `PORT` | HTTP port | `5000` |
| `SPRING_PROFILES_ACTIVE` | `dev` or `prod` | `dev` |
| `NEXUS_CORS_ALLOWED_ORIGINS` | Allowed browser origins (required in prod) | `http://localhost:5173` |
| `NEXUS_FRONTEND_BASE_URL` | Frontend URL used in emails and QR codes | `http://localhost:5173` |
| `NEXUS_STORAGE_DIR` | Private document directory | `./storage/documents` |
| `NEXUS_TESSDATA_PATH` | Folder containing `eng.traineddata` | `./tessdata` |
| `NEXUS_OPENROUTER_API_KEY` | OpenRouter key; without it analyses are marked failed | `<openrouter-api-key>` |
| `NEXUS_OPENROUTER_MODEL` | OpenRouter model | `openrouter/free` |
| `NEXUS_RAZORPAY_KEY_ID` | Razorpay key ID; without keys, orders are refused | `rzp_test_<key-id>` |
| `NEXUS_RAZORPAY_KEY_SECRET` | Razorpay key secret | `<razorpay-key-secret>` |
| `NEXUS_RAZORPAY_WEBHOOK_SECRET` | Webhook secret; without it webhooks are refused | `<webhook-secret>` |
| `NEXUS_PAYMENTS_MOCK_ENABLED` | Simulated payments, dev profile only | `false` |
| `NEXUS_MAIL_HOST`, `NEXUS_MAIL_PORT` | SMTP server | `smtp.gmail.com`, `587` |
| `NEXUS_MAIL_USERNAME`, `NEXUS_MAIL_PASSWORD` | SMTP credentials; without a sender, no email is sent | `<smtp-user>`, `<smtp-app-password>` |
| `NEXUS_MAIL_FROM` | Sender address | defaults to `NEXUS_MAIL_USERNAME` |
| `NEXUS_NOTIFICATIONS_ENABLED` | Turn emails on or off | `true` |
| `NEXUS_REMINDERS_ENABLED`, `NEXUS_REMINDERS_CRON`, `NEXUS_REMINDERS_ZONE`, `NEXUS_REMINDERS_MIN_IDLE`, `NEXUS_REMINDERS_INTERVAL` | Reminder schedule | daily 09:00 Asia/Kolkata, after 2 days idle, every 3 days |
| `NEXUS_INSTITUTION_NAME`, `NEXUS_INSTITUTION_ADDRESS` | Printed on the certificate | `Nexus College` |
| `NEXUS_CERTIFICATE_VERIFY_BASE_URL` | QR code target | `<NEXUS_FRONTEND_BASE_URL>/verify` |
| `NEXUS_SWAGGER_ENABLED` | Swagger UI in prod | `false` |
| `NEXUS_STAFF_PASSWORD` | Non-interactive password for `provision-staff.ps1` | prompted if unset |
| `NEXUS_DEV_SEED_PASSWORD` | Password for seeded accounts | generated if unset |

### Tests

| Variable | Description |
|---|---|
| `NEXUS_TEST_DB_URL`, `NEXUS_TEST_DB_USERNAME`, `NEXUS_TEST_DB_PASSWORD` | A separate, disposable database used by integration and E2E tests |

### Frontend

| Variable | Description | Default |
|---|---|---|
| `VITE_API_URL` | Base URL of the Spring Boot API | `http://localhost:5000/api` |

## Testing

| Suite | Command (folder) | Result |
|---|---|---|
| Backend: unit, integration and end-to-end | `.\mvnw.cmd verify "-Dnexus.test.requireDb=true"` (`backend-spring`) | 259 tests, 0 failures, 0 skipped |
| Frontend: component tests | `npm test` (`frontend`) | 19 tests passed |
| Frontend: full-stack E2E | `npm run test:e2e` (`frontend`) | 5 tests passed |

**Backend.** Run with JDK 21 selected (`. .\scripts\use-jdk21.ps1`). Database tests use the `nexus_test` database from `NEXUS_TEST_DB_*`. Without `-Dnexus.test.requireDb=true` they are skipped when no test database is configured; with it, a missing database fails the build. Real OCR runs on sample images and PDFs; these tests read `backend-spring\tessdata\eng.traineddata` directly (they do not use `NEXUS_TESSDATA_PATH`), so place the file there first, as described in [OCR setup](#ocr-setup). Razorpay, OpenRouter and SMTP are replaced by local HTTP and SMTP stubs. The suite includes clearance-lifecycle end-to-end tests covering:

- registration through Lab, HOD and Principal approval, including dues payment;
- certificate generation, QR decoding, public verification and the ZIP locker;
- rejection and resubmission, and automatic rejection on a critical AI finding;
- the boundaries between the four roles.

**Frontend component tests.** Vitest with jsdom and Testing Library; the API module is mocked. They cover:

- the API client: base URL, token header, session expiry and error messages;
- login, registration and certificate verification pages;
- the student dashboard: resubmission, analysis status and retry, Razorpay checkout, download errors;
- the staff review table: approve, reject, stage filtering and automatic rejection.

**Frontend E2E.** These tests start the built backend jar against the test database and drive the full lifecycle through the frontend's own API client: registration, uploads, dues, payment, three-stage approval, certificate, ZIP, verification, rejection and resubmission, automatic rejection, role boundaries and session expiry. Only Razorpay and the AI provider are stubbed. Build the jar first, and run the tests in the same PowerShell session so the backend starts with JDK 21:

```powershell
cd backend-spring; . .\scripts\use-jdk21.ps1; .\mvnw.cmd -DskipTests package
cd ..\frontend; npm run test:e2e
```

Every user the E2E run creates is deleted afterwards. See [`frontend/e2e/README.md`](frontend/e2e/README.md).

## Screenshots

Screenshots have not been added yet. To add them, save PNG files in `docs/screenshots/` and reference them here, for example:

```markdown
![Student dashboard](docs/screenshots/student-dashboard.png)
```

Suggested views:

| View | Suggested file |
|---|---|
| Login | `docs/screenshots/login.png` |
| Student dashboard (status heatmap, document vault, dues) | `docs/screenshots/student-dashboard.png` |
| Lab / HOD / Principal review queue | `docs/screenshots/review-queue.png` |
| Review dialog with AI analysis | `docs/screenshots/review-dialog.png` |
| Clearance certificate PDF | `docs/screenshots/certificate.png` |
| Public QR verification page | `docs/screenshots/verify.png` |

Use seeded or test accounts so no real personal data appears in screenshots.

## Security considerations

- **Password hashing.** Passwords are hashed with bcrypt (cost 10) and never logged. Login failures are rate-limited per account and per client address, and a failed login does not reveal whether the email exists.
- **JWT authentication.** Tokens are signed with HS256 using a secret of at least 32 bytes from the environment, and expire after one day. The application refuses to start without a valid secret. This is a custom interceptor, not Spring Security.
- **Role-based authorization.** Every protected endpoint checks the caller's role and ownership. Students only see their own applications, dues and documents, and each staff role can act only on applications at its own stage. Registration always creates a student; staff accounts are created offline with `provision-staff.ps1`.
- **Private file storage.** Uploaded files are stored outside any web-served folder under SHA-256 content keys, with type and size validated on upload. They are downloaded only through authenticated API endpoints; there are no public upload URLs.
- **Payment verification.** The amount is computed on the server from the student's outstanding dues, never taken from the browser. The Razorpay checkout signature (HMAC-SHA256) is verified with a constant-time comparison, and the payment is then fetched from Razorpay to confirm its status and amount before dues are cleared.
- **Webhook verification.** Webhooks are accepted only with a valid `X-Razorpay-Signature` computed with the webhook secret. Each event ID is recorded, so a redelivered event is not applied twice.
- **Public QR verification.** The verification page confirms that a certificate is genuine but masks the student's name and email (for example `Ananya R.`, `st***@example.com`).
- **Secrets.** All credentials come from environment variables or gitignored `.env` files; `.env.example` contains placeholders only. Mock payments cannot be enabled outside the dev profile, and production error responses include no stack traces.

## Project status and future improvements

### Current status

- The React frontend is fully connected to the Spring Boot backend and PostgreSQL. All four roles, document upload and download, OCR and AI analysis, approval and rejection, dues and CSV import, Razorpay payments, certificates, QR verification, ZIP downloads and email notifications are implemented and covered by automated tests.
- Nexus was originally built on Node.js/Express with MongoDB. That backend has been fully replaced by Spring Boot and PostgreSQL and removed from the repository; PostgreSQL starts with fresh data, and no MongoDB data is migrated.
- The application has been run and tested locally only. **It has not been deployed.**

### Known limitations

- **External services need configuration.** OpenRouter, Razorpay and SMTP must be configured with real (test) credentials. Without them:
  - AI analyses are marked failed, which blocks approval;
  - payment orders are refused, unless mock payments are enabled in development;
  - no emails are sent.
- **Razorpay is tested against stubs.** Automated tests use local stubs and the dev mock mode; the hosted Razorpay Checkout has not been exercised against Razorpay's test environment in a browser.
- **Notifications are email-only.** There is no in-app notification screen.
- **Local file storage only.** Documents are stored on the local file system, so a multi-instance deployment would need shared or object storage.
- **OCR is English-only** and depends on the JDK runtime requirement described above.

### Possible improvements

- In-app notifications alongside email.
- Object storage (for example S3-compatible) for documents.
- A deployment setup with production configuration for CORS, the verification URL and the Razorpay webhook.
- Browser-level UI tests for the staff dashboards.
- An admin interface for staff account management instead of the command-line script.
