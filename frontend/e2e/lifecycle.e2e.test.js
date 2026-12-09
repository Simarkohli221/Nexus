// Full-stack clearance lifecycle through the frontend's own API client (src/services/api.js)
// against the real Spring Boot backend and PostgreSQL. See e2e/README.md.
import { beforeAll, describe, expect, inject, it } from "vitest";
import {
  applicationApi, authApi, certificateApi, csvApi, duesApi, errorMessage, onSessionExpired, paymentApi,
} from "../src/services/api.js";
import { E2E_EMAIL_DOMAIN, pgClient } from "./globalSetup.js";
import { textPdf } from "./documents.js";

const PASSWORD = "E2e-Clearance-2026";
let counter = 0;
const email = (name) => `${name}.${Date.now().toString(36)}${counter++}@${E2E_EMAIL_DOMAIN}`;

/** Signs in through the API and keeps the session where the app keeps it. */
async function login(address) {
  const { data } = await authApi.login({ email: address, password: PASSWORD });
  localStorage.setItem("nexus_token", data.token);
  localStorage.setItem("nexus_user", JSON.stringify(data.user));
  return { ...data.user, token: data.token };
}
const as = (session) => localStorage.setItem("nexus_token", session.token);

async function registerStudent(name) {
  const address = email(name.split(" ")[0].toLowerCase());
  const { status, data } = await authApi.register({ name, email: address, password: PASSWORD });
  expect(status).toBe(201);
  expect(data.user.role).toBe("student");
  return login(address);
}

/**
 * Staff accounts are provisioned by an administrator (command line), never through the
 * app. The test registers the account and gives it its staff role directly in the test database.
 */
async function staff(role, name) {
  const address = email(role);
  await authApi.register({ name, email: address, password: PASSWORD });
  const client = pgClient();
  await client.connect();
  await client.query("update users set role = $1 where email = $2", [role, address]);
  await client.end();
  const session = await login(address);
  expect(session.role).toBe(role);
  return session;
}

const status = async (promise) => {
  try {
    return (await promise).status;
  } catch (e) {
    return e.response?.status ?? e;
  }
};

async function uploadAll(session, id, overrides = {}) {
  as(session);
  const docs = {
    id: textPdf("STUDENT IDENTITY CARD", "Roll number 2023800048"),
    library: textPdf("LIBRARY RECEIPT", "All borrowed books returned"),
    lab: textPdf("LABORATORY CLEARANCE", "Equipment returned"),
    ...overrides,
  };
  let application;
  for (const [type, blob] of Object.entries(docs)) {
    const form = new FormData();
    form.append("type", type);
    form.append("document", blob, `${type}.pdf`);
    ({ data: { application } } = await applicationApi.upload(id, form));
  }
  return application;
}

async function queue(session) {
  as(session);
  return (await applicationApi.list()).data.map((a) => a._id);
}

async function pay(student) {
  as(student);
  const { data } = await paymentApi.createOrder();
  expect(data.mock).toBe(false);
  expect(data.key).toMatch(/^rzp_test_/);
  // The Razorpay popup: the customer pays, and checkout hands back id + signature.
  const res = await fetch(inject("razorpayControl"), {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ orderId: data.order.id, status: "captured" }),
  });
  const { paymentId, signature } = await res.json();
  return paymentApi.verify({ razorpay_order_id: data.order.id, razorpay_payment_id: paymentId, razorpay_signature: signature });
}

let lab;
let hod;
let principal;

beforeAll(async () => {
  lab = await staff("lab", "Lab In-charge");
  hod = await staff("hod", "Head of Department");
  principal = await staff("principal", "Principal");
});

describe("clearance lifecycle", () => {
  it("takes a student from registration to a verified certificate", async () => {
    const student = await registerStudent("Asha Rao");
    as(student);
    expect((await authApi.me()).data.user.email).toBe(student.email);

    const { data: created } = await applicationApi.create();
    const id = created.application._id;
    const application = await uploadAll(student, id);
    for (const d of application.documents) {
      expect(d.analysis.status).toBe("completed");
      expect(d.url).toBe(`/applications/${id}/documents/${d.type}`);
    }
    expect(application.aiAnalysis.summary).toContain("Identity card");

    // Private documents download with the token (owner and reviewer), as ReviewTable opens them.
    const { data: own } = await applicationApi.document(application.documents[0].url);
    expect(own).toBeInstanceOf(Blob);
    expect((await own.text()).startsWith("%PDF-")).toBe(true);
    as(lab);
    expect((await applicationApi.document(`/applications/${id}/documents/lab`)).status).toBe(200);

    // Lab bulk-uploads dues as CSV; the approval waits for payment.
    const csv = new FormData();
    csv.append("file", new Blob([`studentId,libraryDue,labDue,feesDue\n${student._id},120.50,80,0\n`], { type: "text/csv" }), "dues.csv");
    expect((await csvApi.upload(csv)).data.count).toBe(1);
    expect(await queue(lab)).toContain(id);
    as(lab);
    await expect(applicationApi.approve(id, "ok")).rejects.toMatchObject({
      response: { status: 400, data: { message: "Clear pending dues before approval" } },
    });

    as(student);
    expect((await duesApi.get(student._id)).data).toMatchObject({ libraryDue: 120.5, labDue: 80, status: "pending" });
    const paid = await pay(student);
    expect(paid.data.payment.status).toBe("paid");
    expect(paid.data.dues.status).toBe("cleared");

    as(lab);
    expect((await applicationApi.approve(id, "Lab equipment returned")).data.application.currentStage).toBe("hod");
    expect(await queue(lab)).not.toContain(id);
    expect(await queue(hod)).toContain(id);
    as(hod);
    await applicationApi.approve(id, "No departmental dues");
    expect(await queue(principal)).toContain(id);
    as(principal);
    const final = (await applicationApi.approve(id, "Cleared")).data.application;
    expect(final).toMatchObject({ status: "approved", currentStage: "completed" });
    expect(final.timeline.map((t) => `${t.role}:${t.action}`)).toEqual([
      "student:created", "lab:approved", "hod:approved", "principal:approved",
    ]);

    as(student);
    const certificate = await certificateApi.download(id);
    expect(certificate.headers["content-type"]).toContain("application/pdf");
    expect((await certificate.data.text()).startsWith("%PDF-")).toBe(true);
    const zip = await certificateApi.zip(id);
    expect(zip.data.size).toBeGreaterThan(1000);
    expect(new Uint8Array(await zip.data.arrayBuffer()).slice(0, 2)).toEqual(new Uint8Array([0x50, 0x4b]));

    // The QR target page calls the public verification without a session.
    localStorage.removeItem("nexus_token");
    const { data: verification } = await certificateApi.verify(id);
    expect(verification).toMatchObject({ valid: true, applicationId: id, status: "approved", issuedBy: "Nexus E2E Institute" });
    expect(JSON.stringify(verification)).not.toContain(student.email);
  });

  it("lets a rejected student resubmit and get cleared", async () => {
    const student = await registerStudent("Vikram Nair");
    as(student);
    const first = (await applicationApi.create()).data.application._id;
    await uploadAll(student, first);
    as(lab);
    await applicationApi.approve(first, "ok");
    as(hod);
    const rejected = (await applicationApi.reject(first, "Project report not submitted")).data.application;
    expect(rejected.status).toBe("rejected");
    expect(rejected.timeline.at(-1)).toMatchObject({ role: "hod", action: "rejected", comment: "Project report not submitted" });

    as(student);
    const mine = (await applicationApi.list()).data;
    expect(mine[0]).toMatchObject({ _id: first, status: "rejected" });
    // The certificate of a rejected application is refused, with a readable message.
    const refusal = await certificateApi.download(first).catch((e) => e);
    expect(refusal.response.status).toBe(400);
    expect(await errorMessage(refusal, "fallback")).not.toBe("fallback");

    const second = (await applicationApi.create()).data.application._id;
    expect(second).not.toBe(first);
    await uploadAll(student, second);
    for (const reviewer of [lab, hod, principal]) {
      as(reviewer);
      await applicationApi.approve(second, "ok");
    }
    as(student);
    const after = (await applicationApi.list()).data;
    expect(after.map((a) => a.status)).toEqual(["approved", "rejected"]);
  });

  it("rejects automatically when the AI reports a critical issue", async () => {
    const student = await registerStudent("Kabir Singh");
    as(student);
    const id = (await applicationApi.create()).data.application._id;
    await uploadAll(student, id, { library: textPdf("LIBRARY NOTICE", "UNPAID FINE") });
    as(lab);
    const outcome = await applicationApi.approve(id, "checking").catch((e) => e);
    expect(outcome.response.status).toBe(400);
    expect(outcome.response.data.message).toBe("Application rejected due to critical document issues");
    expect(outcome.response.data.application.status).toBe("rejected");
  });
});

describe("authorization boundaries", () => {
  it("keeps every role to its own work", async () => {
    const student = await registerStudent("Meera Iyer");
    const other = await registerStudent("Rohan Gupta");
    as(student);
    const id = (await applicationApi.create()).data.application._id;
    await uploadAll(student, id);

    // Registration never grants a staff role.
    const { data: sneaky } = await authApi.register({ name: "Sneaky", email: email("sneaky"), password: PASSWORD, role: "principal" });
    expect(sneaky.user.role).toBe("student");

    as(other);
    expect((await applicationApi.list()).data).toEqual([]);
    expect(await status(applicationApi.document(`/applications/${id}/documents/id`))).toBe(403);
    expect(await status(certificateApi.zip(id))).toBe(403);
    expect(await status(duesApi.get(student._id))).toBe(403);
    expect(await status(applicationApi.approve(id, "self"))).toBe(403);
    expect(await status(duesApi.set({ studentId: other._id, libraryDue: 0 }))).toBe(403);

    as(lab);
    expect(await status(applicationApi.create())).toBe(403);
    as(hod);
    expect(await status(applicationApi.approve(id, "too early"))).toBe(403);
    expect(await status(paymentApi.createOrder())).toBe(403);
    expect(await queue(hod)).not.toContain(id);
    as(principal);
    expect(await status(applicationApi.reject(id, "too early"))).toBe(403);
  });

  it("ends the session when the token is rejected", async () => {
    let expired = 0;
    const stop = onSessionExpired(() => expired++);
    localStorage.setItem("nexus_token", "not.a.valid-token");
    localStorage.setItem("nexus_user", "{}");
    expect(await status(applicationApi.list())).toBe(401);
    expect(expired).toBe(1);
    expect(localStorage.getItem("nexus_token")).toBeNull();
    // Wrong credentials are not a session expiry (the API answers 400, as the Node backend did).
    expect(await status(authApi.login({ email: email("nobody"), password: "wrong-password" }))).toBe(400);
    expect(expired).toBe(1);
    stop();
  });
});
