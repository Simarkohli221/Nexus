import { beforeEach, describe, expect, it, vi } from "vitest";
import { fireEvent, screen, waitFor } from "@testing-library/react";
import { renderPage } from "../test/render.jsx";

vi.mock("react-hot-toast", () => {
  const toast = Object.assign(vi.fn(), { success: vi.fn(), error: vi.fn() });
  return { default: toast };
});

vi.mock("../services/api.js", async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    authApi: { login: vi.fn(), register: vi.fn(), logout: vi.fn(() => Promise.resolve()), me: vi.fn() },
    applicationApi: {
      create: vi.fn(), list: vi.fn(), approve: vi.fn(), reject: vi.fn(), upload: vi.fn(),
      reanalyze: vi.fn(), document: vi.fn(),
    },
    duesApi: { get: vi.fn(), set: vi.fn() },
    paymentApi: { createOrder: vi.fn(), verify: vi.fn() },
    certificateApi: { download: vi.fn(), verify: vi.fn(), zip: vi.fn() },
    csvApi: { upload: vi.fn() },
  };
});

const { authApi, applicationApi, duesApi, paymentApi, certificateApi } = await import("../services/api.js");
const { default: toast } = await import("react-hot-toast");
const { default: Register } = await import("./Register.jsx");
const { default: Login } = await import("./Login.jsx");
const { default: VerifyCertificate } = await import("./VerifyCertificate.jsx");
const { default: StudentDashboard } = await import("./student/StudentDashboard.jsx");
const { default: ReviewTable } = await import("../components/ReviewTable.jsx");

const student = { _id: "a".repeat(24), id: "a".repeat(24), name: "Asha Rao", email: "asha@college.edu", role: "student" };

const application = (overrides = {}) => ({
  _id: "b".repeat(24),
  studentId: { _id: student._id, name: student.name, email: student.email },
  status: "pending",
  currentStage: "lab",
  documents: [],
  aiAnalysis: null,
  timeline: [{ _id: "c".repeat(24), role: "student", action: "created", comment: null, date: "2026-12-01T10:00:00Z" }],
  createdAt: "2026-12-01T10:00:00Z",
  updatedAt: "2026-12-01T10:00:00Z",
  ...overrides,
});

beforeEach(() => {
  vi.clearAllMocks();
});

describe("Register", () => {
  it("registers a student without offering staff roles", async () => {
    authApi.register.mockResolvedValue({ data: { message: "Student registered successfully", user: student } });
    renderPage(<Register />);
    expect(screen.queryByRole("combobox")).toBeNull();
    fireEvent.change(screen.getAllByRole("textbox")[0], { target: { value: "Asha Rao" } });
    fireEvent.change(screen.getAllByRole("textbox")[1], { target: { value: "asha@college.edu" } });
    fireEvent.change(document.querySelector("input[type=password]"), { target: { value: "secret123" } });
    fireEvent.click(screen.getByRole("button", { name: /create account/i }));
    await waitFor(() => expect(authApi.register).toHaveBeenCalledWith({
      name: "Asha Rao", email: "asha@college.edu", password: "secret123",
    }));
    expect(toast.success).toHaveBeenCalledWith("Registered. Please log in.");
  });
});

describe("Login", () => {
  it("stores the Spring token and user", async () => {
    authApi.login.mockResolvedValue({ data: { message: "Login successful", token: "jwt", role: "lab", user: { ...student, role: "lab" } } });
    renderPage(<Login />);
    fireEvent.change(screen.getByPlaceholderText("you@college.edu"), { target: { value: "lab@college.edu" } });
    fireEvent.change(document.querySelector("input[type=password]"), { target: { value: "secret123" } });
    fireEvent.click(screen.getByRole("button", { name: /sign in/i }));
    await waitFor(() => expect(localStorage.getItem("nexus_token")).toBe("jwt"));
    expect(JSON.parse(localStorage.getItem("nexus_user")).role).toBe("lab");
  });

  it("shows the server's error message", async () => {
    authApi.login.mockRejectedValue({ response: { status: 401, data: { message: "Invalid credentials" } } });
    renderPage(<Login />);
    fireEvent.change(screen.getByPlaceholderText("you@college.edu"), { target: { value: "x@college.edu" } });
    fireEvent.change(document.querySelector("input[type=password]"), { target: { value: "nope" } });
    fireEvent.click(screen.getByRole("button", { name: /sign in/i }));
    await waitFor(() => expect(toast.error).toHaveBeenCalledWith("Invalid credentials"));
  });
});

describe("VerifyCertificate", () => {
  it("shows a valid certificate's masked details", async () => {
    certificateApi.verify.mockResolvedValue({ data: {
      valid: true, studentName: "Asha R.", email: "as***@college.edu", applicationId: "x", status: "approved",
      approvedAt: "2026-12-02T10:00:00Z", issuedBy: "Nexus Institute",
    } });
    renderPage(<VerifyCertificate />);
    expect(await screen.findByText("Certificate is genuine")).toBeTruthy();
    expect(screen.getByText(/Asha R\./)).toBeTruthy();
    expect(screen.getByText(/Nexus Institute/)).toBeTruthy();
  });

  it("reports an invalid certificate", async () => {
    certificateApi.verify.mockRejectedValue({ response: { status: 404, data: { message: "Certificate not found", valid: false } } });
    renderPage(<VerifyCertificate />);
    expect(await screen.findByText("Verification failed")).toBeTruthy();
    expect(screen.getByText("Certificate not found")).toBeTruthy();
  });
});

describe("StudentDashboard", () => {
  it("offers a new application after a rejection, with the reason", async () => {
    applicationApi.list.mockResolvedValue({ data: [application({
      status: "rejected", currentStage: "hod",
      timeline: [
        { _id: "1", role: "student", action: "created", date: "2026-12-01T10:00:00Z" },
        { _id: "2", role: "hod", action: "rejected", comment: "Project report missing", date: "2026-12-02T10:00:00Z" },
      ],
    })] });
    duesApi.get.mockRejectedValue({ response: { status: 404 } });
    applicationApi.create.mockResolvedValue({ data: { application: application() } });
    renderPage(<StudentDashboard />, { user: student });
    expect(await screen.findByText("Project report missing")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: /start new application/i }));
    await waitFor(() => expect(applicationApi.create).toHaveBeenCalled());
  });

  it("shows each document's analysis and retries a failed one", async () => {
    applicationApi.list.mockResolvedValue({ data: [application({ documents: [
      { type: "id", name: "id.pdf", url: "/applications/x/documents/id", analysis: { status: "completed" } },
      { type: "lab", name: "lab.pdf", url: "/applications/x/documents/lab", analysis: { status: "failed", error: "AI provider unavailable" } },
    ] })] });
    duesApi.get.mockResolvedValue({ data: { libraryDue: 0, labDue: 0, feesDue: 0, status: "cleared" } });
    applicationApi.reanalyze.mockResolvedValue({ data: {} });
    renderPage(<StudentDashboard />, { user: student });
    expect(await screen.findByText("AI check complete")).toBeTruthy();
    expect(screen.getByText("Analysis failed")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: /retry analysis/i }));
    await waitFor(() => expect(applicationApi.reanalyze).toHaveBeenCalledWith("b".repeat(24), "lab"));
  });

  it("opens Razorpay checkout with the server's key and order, then verifies", async () => {
    applicationApi.list.mockResolvedValue({ data: [application()] });
    duesApi.get.mockResolvedValue({ data: { libraryDue: 120.5, labDue: 80, feesDue: 0, status: "pending" } });
    paymentApi.createOrder.mockResolvedValue({ data: {
      message: "Order created", key: "rzp_test_key", mock: false,
      order: { id: "order_1", amount: 20050, currency: "INR", receipt: "r", status: "created" },
    } });
    paymentApi.verify.mockResolvedValue({ data: {} });
    let options;
    window.Razorpay = vi.fn(function Razorpay(o) { options = o; this.open = vi.fn(); });
    renderPage(<StudentDashboard />, { user: student });
    expect(await screen.findAllByText("₹ 200.5")).toHaveLength(2);
    fireEvent.click(screen.getByRole("button", { name: /pay now/i }));
    await waitFor(() => expect(window.Razorpay).toHaveBeenCalled());
    expect(paymentApi.createOrder).toHaveBeenCalledWith();
    expect(options).toMatchObject({ key: "rzp_test_key", amount: 20050, currency: "INR", order_id: "order_1" });
    await options.handler({ razorpay_order_id: "order_1", razorpay_payment_id: "pay_1", razorpay_signature: "sig" });
    expect(paymentApi.verify).toHaveBeenCalledWith({
      razorpay_order_id: "order_1", razorpay_payment_id: "pay_1", razorpay_signature: "sig",
    });
    delete window.Razorpay;
  });

  it("shows the server's message when the certificate is not available", async () => {
    applicationApi.list.mockResolvedValue({ data: [application({ status: "approved", currentStage: "completed" })] });
    duesApi.get.mockRejectedValue({ response: { status: 404 } });
    certificateApi.download.mockRejectedValue({ response: { status: 400, data: new Blob([JSON.stringify({ message: "Certificate unavailable" })]) } });
    renderPage(<StudentDashboard />, { user: student });
    fireEvent.click(await screen.findByRole("button", { name: /download certificate/i }));
    await waitFor(() => expect(toast.error).toHaveBeenCalledWith("Certificate unavailable"));
  });
});

describe("ReviewTable", () => {
  const pending = application({ documents: [
    { type: "id", name: "id.pdf", url: "/applications/x/documents/id", analysis: { status: "completed" } },
  ] });

  it("approves with the reviewer's comment", async () => {
    applicationApi.list.mockResolvedValue({ data: [pending] });
    applicationApi.approve.mockResolvedValue({ data: { message: "Application approved successfully" } });
    renderPage(<ReviewTable stage="lab" title="Lab" subtitle="" />, { user: { ...student, role: "lab" } });
    fireEvent.click(await screen.findByRole("button", { name: /review/i }));
    expect(screen.getByText("AI: completed")).toBeTruthy();
    fireEvent.change(screen.getByPlaceholderText(/add a note/i), { target: { value: "All good" } });
    fireEvent.click(screen.getByRole("button", { name: /approve/i }));
    await waitFor(() => expect(applicationApi.approve).toHaveBeenCalledWith(pending._id, "All good"));
    expect(toast.success).toHaveBeenCalledWith("Application approved");
  });

  it("rejects with the comment as the reason", async () => {
    applicationApi.list.mockResolvedValue({ data: [pending] });
    applicationApi.reject.mockResolvedValue({ data: {} });
    renderPage(<ReviewTable stage="lab" title="Lab" subtitle="" />, { user: { ...student, role: "lab" } });
    fireEvent.click(await screen.findByRole("button", { name: /review/i }));
    fireEvent.change(screen.getByPlaceholderText(/add a note/i), { target: { value: "Lab manual missing" } });
    fireEvent.click(screen.getByRole("button", { name: /reject/i }));
    await waitFor(() => expect(applicationApi.reject).toHaveBeenCalledWith(pending._id, "Lab manual missing"));
  });

  it("lists only applications at the reviewer's stage", async () => {
    applicationApi.list.mockResolvedValue({ data: [pending] });
    renderPage(<ReviewTable stage="hod" title="HOD" subtitle="" />, { user: { ...student, role: "hod" } });
    expect(await screen.findByText("No applications at this stage.")).toBeTruthy();
  });

  it("closes the review when an approval ends in an automatic rejection", async () => {
    applicationApi.list.mockResolvedValueOnce({ data: [pending] }).mockResolvedValue({ data: [] });
    applicationApi.approve.mockRejectedValue({ response: { status: 400, data: {
      message: "Application rejected due to critical document issues", application: { ...pending, status: "rejected" },
    } } });
    renderPage(<ReviewTable stage="lab" title="Lab" subtitle="" />, { user: { ...student, role: "lab" } });
    fireEvent.click(await screen.findByRole("button", { name: /review/i }));
    fireEvent.click(screen.getByRole("button", { name: /approve/i }));
    await waitFor(() => expect(toast.error).toHaveBeenCalledWith("Application rejected due to critical document issues"));
    expect(await screen.findByText("No applications at this stage.")).toBeTruthy();
  });
});
