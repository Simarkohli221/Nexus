// Local stand-ins for the two external services the backend calls during the E2E run.
// Nothing else is replaced: PostgreSQL, storage, PDF text extraction, certificates and the
// whole Spring Boot application are real.
import http from "node:http";
import crypto from "node:crypto";

export const RAZORPAY_KEY_ID = "rzp_test_E2eStubKey01";
export const RAZORPAY_KEY_SECRET = "e2e-stub-secret-not-a-real-key";

const readBody = (req) =>
  new Promise((resolve) => {
    let body = "";
    req.on("data", (c) => (body += c));
    req.on("end", () => resolve(body));
  });

const send = (res, status, body) => {
  res.writeHead(status, { "Content-Type": "application/json" });
  res.end(JSON.stringify(body));
};

const listen = (server) =>
  new Promise((resolve) => server.listen(0, "127.0.0.1", () => resolve(server.address().port)));

/** OpenAI-compatible chat completions: the verdict follows the extracted document text. */
export async function startAiStub() {
  const server = http.createServer(async (req, res) => {
    const body = await readBody(req);
    let analysis = { document_type: "Unknown", summary: "Unrecognised document", issues: ["Document unreadable"] };
    if (body.includes("FINE")) {
      analysis = { document_type: "Library Receipt", summary: "Unpaid fine", issues: ["Library fine outstanding"] };
    } else if (body.includes("IDENTITY")) {
      analysis = { document_type: "ID Card", summary: "Identity card of the student", issues: [] };
    } else if (body.includes("LIBRARY")) {
      analysis = { document_type: "Library Receipt", summary: "All books returned", issues: [] };
    } else if (body.includes("LABORATORY")) {
      analysis = { document_type: "Lab Clearance", summary: "Equipment returned", issues: [] };
    }
    send(res, 200, {
      id: "gen-e2e",
      choices: [{ index: 0, message: { role: "assistant", content: JSON.stringify(analysis) } }],
    });
  });
  const port = await listen(server);
  return { url: `http://127.0.0.1:${port}`, close: () => server.close() };
}

/**
 * Razorpay REST API (orders, payments, capture) with Basic auth, plus a control endpoint
 * the tests use to complete a checkout as the Razorpay popup would.
 */
export async function startRazorpayStub() {
  const orders = new Map();
  const payments = new Map();
  let sequence = 0;
  const expectedAuth = "Basic " + Buffer.from(`${RAZORPAY_KEY_ID}:${RAZORPAY_KEY_SECRET}`).toString("base64");

  const server = http.createServer(async (req, res) => {
    const body = await readBody(req);
    const url = new URL(req.url, "http://stub");
    if (url.pathname === "/__control/payments" && req.method === "POST") {
      const { orderId, status } = JSON.parse(body);
      const order = orders.get(orderId);
      if (!order) return send(res, 404, { error: "unknown order" });
      const id = `pay_E2e${++sequence}`;
      payments.set(id, { id, entity: "payment", order_id: orderId, amount: order.amount, currency: order.currency,
        status, amount_refunded: 0 });
      const signature = crypto.createHmac("sha256", RAZORPAY_KEY_SECRET).update(`${orderId}|${id}`).digest("hex");
      return send(res, 200, { paymentId: id, signature });
    }
    if (req.headers.authorization !== expectedAuth) {
      return send(res, 401, { error: { code: "BAD_REQUEST_ERROR", description: "Authentication failed" } });
    }
    const path = url.pathname.replace(/^\/v1/, "");
    if (req.method === "POST" && path === "/orders") {
      const request = JSON.parse(body);
      const id = `order_E2e${++sequence}`;
      const order = { id, entity: "order", amount: request.amount, amount_paid: 0, currency: request.currency,
        receipt: request.receipt, status: "created" };
      orders.set(id, order);
      return send(res, 200, order);
    }
    let m = path.match(/^\/payments\/([^/]+)$/);
    if (req.method === "GET" && m) {
      const payment = payments.get(m[1]);
      return payment ? send(res, 200, payment) : send(res, 400, { error: { code: "BAD_REQUEST_ERROR" } });
    }
    m = path.match(/^\/payments\/([^/]+)\/capture$/);
    if (req.method === "POST" && m) {
      const payment = payments.get(m[1]);
      if (!payment || payment.status !== "authorized") return send(res, 400, { error: { code: "BAD_REQUEST_ERROR" } });
      payment.status = "captured";
      return send(res, 200, payment);
    }
    send(res, 404, { error: { code: "NOT_FOUND" } });
  });
  const port = await listen(server);
  return { url: `http://127.0.0.1:${port}`, close: () => server.close() };
}
