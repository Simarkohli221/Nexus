# Frontend end-to-end tests

`npm run test:e2e` runs the clearance lifecycle through the frontend's own API client
(`src/services/api.js`) against the **real Spring Boot backend and PostgreSQL**:

- `globalSetup.js` starts the built backend jar on the **test** database
  (`NEXUS_TEST_DB_URL` / `_USERNAME` / `_PASSWORD` from `backend-spring/.env` or the
  environment) with profile `e2e`, so the developer `.env` keys are not loaded.
- Only the external services are stubbed (`stubs.js`): Razorpay and the AI provider.
  Notifications are disabled here; the backend suite covers them with an SMTP stub.
- Staff accounts are registered and then given their role in the test database
  (in production they are provisioned with `backend-spring/scripts/provision-staff.ps1`).
- Every user the run creates uses the `@e2e.nexus.test` domain and is deleted afterwards.
- The backend log is written to `e2e/backend-e2e.log` (gitignored).

Prerequisites (PowerShell):

    cd ..\backend-spring; . .\scripts\use-jdk21.ps1; .\mvnw.cmd -DskipTests package
    cd ..\frontend; npm run test:e2e

Component tests (jsdom, no backend) run with `npm test`.
