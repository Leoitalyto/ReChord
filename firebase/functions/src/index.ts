/**
 * Server side of the Giradischi unlock: install / sign-in register, PayPal
 * one-time payment, exempt list and CSV export.
 *
 * The app never writes to Firestore itself (see firestore.rules); every
 * write happens here with admin rights, after checking who is asking.
 */
import { initializeApp } from "firebase-admin/app";
import { FieldValue, Timestamp, getFirestore } from "firebase-admin/firestore";
import { setGlobalOptions } from "firebase-functions/v2";
import { defineSecret, defineString } from "firebase-functions/params";
import { CallableRequest, HttpsError, onCall, onRequest } from "firebase-functions/v2/https";
import { logger } from "firebase-functions";
import {
  PRICE_CURRENCY,
  PRICE_VALUE,
  addDevice,
  allowedPackage,
  captureIdFromEvent,
  checkCapturedOrder,
  csv,
  decideAccess,
  escapeHtml,
  normalizeEmail,
  shortText,
  validInstallId,
  validOrderId,
} from "./rules";

initializeApp();
const db = getFirestore();

const REGION = "europe-west1";
setGlobalOptions({ region: REGION, maxInstances: 5 });

const PAYPAL_CLIENT_ID = defineSecret("PAYPAL_CLIENT_ID");
const PAYPAL_CLIENT_SECRET = defineSecret("PAYPAL_CLIENT_SECRET");
const PAYPAL_WEBHOOK_ID = defineSecret("PAYPAL_WEBHOOK_ID");
/** PayPal REST base: the sandbox one while testing, the live one after. */
const PAYPAL_API_BASE = defineString("PAYPAL_API_BASE");
/** The owner's Google email: always unlocked, may export and edit exempt users. */
const ADMIN_EMAIL = defineString("ADMIN_EMAIL");

const PAYPAL_SECRETS = [PAYPAL_CLIENT_ID, PAYPAL_CLIENT_SECRET];

// ---------------------------------------------------------------- helpers

interface Caller {
  uid: string;
  email: string;
  name: string;
}

function requireGoogle(request: CallableRequest): Caller {
  const auth = request.auth;
  if (!auth) throw new HttpsError("unauthenticated", "sign_in");
  if (auth.token.firebase?.sign_in_provider !== "google.com") {
    throw new HttpsError("permission-denied", "google_only");
  }
  const email = normalizeEmail(auth.token.email);
  if (!email || auth.token.email_verified !== true) {
    throw new HttpsError("permission-denied", "email");
  }
  return { uid: auth.uid, email, name: shortText(auth.token.name, 120) };
}

function isAdmin(email: string): boolean {
  return normalizeEmail(ADMIN_EMAIL.value()) === email;
}

function requireAdmin(request: CallableRequest): Caller {
  const caller = requireGoogle(request);
  if (!isAdmin(caller.email)) throw new HttpsError("permission-denied", "admin_only");
  return caller;
}

async function accessFor(caller: Caller, installId: string | null) {
  const [exemptDoc, entDoc, userDoc] = await Promise.all([
    db.doc(`exempt/${caller.email}`).get(),
    db.doc(`entitlements/${caller.uid}`).get(),
    db.doc(`users/${caller.uid}`).get(),
  ]);
  const access = decideAccess({
    exempt: exemptDoc.exists || isAdmin(caller.email),
    entitlementStatus: entDoc.get("status"),
    devices: (userDoc.get("devices") as string[] | undefined) ?? [],
    installId,
  });
  const paidAt = entDoc.get("paidAt") as Timestamp | undefined;
  return {
    access,
    admin: isAdmin(caller.email),
    paidAt: paidAt ? paidAt.toMillis() : null,
  };
}

async function paypalToken(): Promise<string> {
  const basic = Buffer.from(`${PAYPAL_CLIENT_ID.value()}:${PAYPAL_CLIENT_SECRET.value()}`).toString("base64");
  const res = await fetch(`${PAYPAL_API_BASE.value()}/v1/oauth2/token`, {
    method: "POST",
    headers: { Authorization: `Basic ${basic}`, "Content-Type": "application/x-www-form-urlencoded" },
    body: "grant_type=client_credentials",
  });
  if (!res.ok) {
    logger.error("PayPal token failed", { status: res.status });
    throw new HttpsError("unavailable", "paypal");
  }
  return ((await res.json()) as { access_token: string }).access_token;
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
async function paypal(path: string, init: { method: string; body?: unknown; requestId?: string }): Promise<{ status: number; json: any }> {
  const token = await paypalToken();
  const headers: Record<string, string> = {
    Authorization: `Bearer ${token}`,
    "Content-Type": "application/json",
    Prefer: "return=representation",
  };
  if (init.requestId) headers["PayPal-Request-Id"] = init.requestId;
  const res = await fetch(`${PAYPAL_API_BASE.value()}${path}`, {
    method: init.method,
    headers,
    body: init.body === undefined ? undefined : JSON.stringify(init.body),
  });
  const text = await res.text();
  let json: unknown = null;
  try {
    json = text ? JSON.parse(text) : null;
  } catch {
    json = null;
  }
  return { status: res.status, json };
}

/** Writes the payment and unlock once; repeated calls for the same order change nothing. */
async function recordPaid(orderId: string, uid: string, captureId: string, payerEmail: string | undefined, source: string) {
  const userDoc = await db.doc(`users/${uid}`).get();
  await db.runTransaction(async (tx) => {
    const payRef = db.doc(`payments/${orderId}`);
    const existing = await tx.get(payRef);
    if (existing.exists && existing.get("status") === "COMPLETED") return;
    const now = FieldValue.serverTimestamp();
    tx.set(payRef, {
      uid,
      email: userDoc.get("email") ?? null,
      payerEmail: payerEmail ?? null,
      amount: PRICE_VALUE,
      currency: PRICE_CURRENCY,
      status: "COMPLETED",
      captureId,
      source,
      paidAt: now,
    }, { merge: true });
    tx.set(db.doc(`entitlements/${uid}`), { status: "paid", orderId, paidAt: now }, { merge: true });
  });
}

// ---------------------------------------------------------------- register

/** First launch and daily check-in of an install. No account needed. */
export const registerInstall = onCall(async (request) => {
  const data = request.data ?? {};
  if (!validInstallId(data.installId)) throw new HttpsError("invalid-argument", "installId");
  const ref = db.doc(`installs/${data.installId}`);
  await db.runTransaction(async (tx) => {
    const doc = await tx.get(ref);
    const now = FieldValue.serverTimestamp();
    tx.set(ref, {
      appVersion: shortText(data.appVersion, 40),
      model: shortText(data.model, 80),
      android: shortText(data.android, 20),
      lastSeen: now,
      ...(doc.exists ? {} : { firstSeen: now }),
    }, { merge: true });
  });
  return { ok: true };
});

/** Called after Google sign-in: records the account and links this phone. */
export const registerUser = onCall(async (request) => {
  const caller = requireGoogle(request);
  const installId = validInstallId(request.data?.installId) ? (request.data.installId as string) : null;
  const userRef = db.doc(`users/${caller.uid}`);
  const exempt = (await db.doc(`exempt/${caller.email}`).get()).exists || isAdmin(caller.email);
  await db.runTransaction(async (tx) => {
    const doc = await tx.get(userRef);
    const now = FieldValue.serverTimestamp();
    const devices = (doc.get("devices") as string[] | undefined) ?? [];
    // Exempt accounts are not limited; for the others a third phone is refused below.
    const next = installId ? (addDevice(devices, installId) ?? (exempt ? [...devices, installId] : devices)) : devices;
    tx.set(userRef, {
      email: caller.email,
      name: caller.name,
      lastSeen: now,
      devices: next,
      ...(doc.exists ? {} : { firstSeen: now }),
    }, { merge: true });
    if (installId) tx.set(db.doc(`installs/${installId}`), { uid: caller.uid, email: caller.email }, { merge: true });
  });
  return accessFor(caller, installId);
});

export const getEntitlement = onCall(async (request) => {
  const caller = requireGoogle(request);
  const installId = validInstallId(request.data?.installId) ? (request.data.installId as string) : null;
  return accessFor(caller, installId);
});

// ---------------------------------------------------------------- PayPal

/** Starts a 5 € one-time PayPal order and returns the page to open. */
export const createPaypalOrder = onCall({ secrets: PAYPAL_SECRETS }, async (request) => {
  const caller = requireGoogle(request);
  const pkg = allowedPackage(request.data?.package);
  const current = await accessFor(caller, null);
  if (current.access === "paid" || current.access === "exempt") {
    throw new HttpsError("already-exists", "already_unlocked");
  }
  const project = process.env.GCLOUD_PROJECT;
  const back = `https://${REGION}-${project}.cloudfunctions.net/paypalReturn?pkg=${encodeURIComponent(pkg)}`;
  const { status, json } = await paypal("/v2/checkout/orders", {
    method: "POST",
    requestId: `${caller.uid}-${Date.now()}`,
    body: {
      intent: "CAPTURE",
      purchase_units: [{
        custom_id: caller.uid,
        description: "Giradischi ReChord",
        amount: { currency_code: PRICE_CURRENCY, value: PRICE_VALUE },
      }],
      payment_source: {
        paypal: {
          experience_context: {
            brand_name: "ReChord",
            locale: "it-IT",
            shipping_preference: "NO_SHIPPING",
            user_action: "PAY_NOW",
            return_url: `${back}&result=ok`,
            cancel_url: `${back}&result=cancel`,
          },
        },
      },
    },
  });
  if (status >= 300 || !json?.id) {
    logger.error("PayPal create failed", { status, debug: json?.debug_id });
    throw new HttpsError("unavailable", "paypal");
  }
  const approve = (json.links ?? []).find((l: { rel?: string }) => l.rel === "payer-action" || l.rel === "approve");
  if (!approve?.href) throw new HttpsError("unavailable", "paypal");
  await db.doc(`payments/${json.id}`).set({
    uid: caller.uid,
    email: caller.email,
    amount: PRICE_VALUE,
    currency: PRICE_CURRENCY,
    status: "CREATED",
    createdAt: FieldValue.serverTimestamp(),
  }, { merge: true });
  return { orderId: json.id as string, approveUrl: approve.href as string };
});

/** Completes the order the user approved on PayPal. Safe to call more than once. */
export const capturePaypalOrder = onCall({ secrets: PAYPAL_SECRETS }, async (request) => {
  const caller = requireGoogle(request);
  const orderId = request.data?.orderId;
  if (!validOrderId(orderId)) throw new HttpsError("invalid-argument", "orderId");
  const installId = validInstallId(request.data?.installId) ? (request.data.installId as string) : null;

  let { status, json: order } = await paypal(`/v2/checkout/orders/${orderId}`, { method: "GET" });
  if (status === 404) throw new HttpsError("not-found", "order");
  if (status >= 300) throw new HttpsError("unavailable", "paypal");
  if (order?.purchase_units?.[0]?.custom_id !== caller.uid) {
    throw new HttpsError("permission-denied", "wrong_user");
  }
  if (order.status === "APPROVED") {
    ({ status, json: order } = await paypal(`/v2/checkout/orders/${orderId}/capture`, {
      method: "POST",
      requestId: `capture-${orderId}`,
      body: {},
    }));
    if (status >= 300 && order?.details?.[0]?.issue !== "ORDER_ALREADY_CAPTURED") {
      logger.warn("PayPal capture failed", { status, debug: order?.debug_id });
      if (order?.details?.[0]?.issue === "INSTRUMENT_DECLINED") return { ...(await accessFor(caller, installId)), result: "declined" };
      throw new HttpsError("unavailable", "paypal");
    }
    if (status >= 300) ({ json: order } = await paypal(`/v2/checkout/orders/${orderId}`, { method: "GET" }));
  }
  if (order.status !== "COMPLETED") {
    return { ...(await accessFor(caller, installId)), result: order.status === "APPROVED" || order.status === "CREATED" || order.status === "PAYER_ACTION_REQUIRED" ? "waiting" : "failed" };
  }
  const check = checkCapturedOrder(order, caller.uid);
  if (check.ok && check.captureId) {
    await recordPaid(orderId, caller.uid, check.captureId, check.payerEmail, "app");
    return { ...(await accessFor(caller, installId)), result: "paid" };
  }
  if (check.pending) {
    await db.doc(`payments/${orderId}`).set({ status: "PENDING", captureId: check.captureId ?? null }, { merge: true });
    return { ...(await accessFor(caller, installId)), result: "pending" };
  }
  logger.warn("Order rejected", { orderId, reason: check.reason });
  return { ...(await accessFor(caller, installId)), result: "failed" };
});

/**
 * Where PayPal sends the buyer back. It only hands the order id to the app;
 * the app then calls capturePaypalOrder, so nothing here can unlock anything.
 */
export const paypalReturn = onRequest((req, res) => {
  const pkg = allowedPackage(req.query.pkg);
  const token = validOrderId(req.query.token) ? (req.query.token as string) : "";
  const result = req.query.result === "ok" ? "ok" : "cancel";
  const intent = `intent://paypal?token=${token}&result=${result}#Intent;scheme=rechord;package=${pkg};end`;
  const href = escapeHtml(intent);
  res.set("Cache-Control", "no-store");
  res.status(200).send(`<!DOCTYPE html><html lang="it"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>ReChord</title>
<style>body{font-family:sans-serif;background:#000;color:#fff;display:flex;min-height:100vh;align-items:center;justify-content:center;margin:0}
a{background:#fff;color:#000;padding:16px 28px;border-radius:28px;text-decoration:none;font-size:18px}</style></head>
<body><a id="back" href="${href}">Torna a ReChord</a>
<script>location.href=document.getElementById('back').href;</script></body></html>`);
});

/** PayPal notifications: a second path to unlock, and the only one that removes an unlock after a refund. */
export const paypalWebhook = onRequest({ secrets: [...PAYPAL_SECRETS, PAYPAL_WEBHOOK_ID] }, async (req, res) => {
  if (req.method !== "POST") {
    res.status(405).end();
    return;
  }
  const header = (name: string) => JSON.stringify(String(req.get(name) ?? ""));
  const verifyBody = `{"auth_algo":${header("paypal-auth-algo")},"cert_url":${header("paypal-cert-url")},` +
    `"transmission_id":${header("paypal-transmission-id")},"transmission_sig":${header("paypal-transmission-sig")},` +
    `"transmission_time":${header("paypal-transmission-time")},"webhook_id":${JSON.stringify(PAYPAL_WEBHOOK_ID.value())},` +
    `"webhook_event":${req.rawBody.toString("utf8")}}`;
  const token = await paypalToken();
  const verify = await fetch(`${PAYPAL_API_BASE.value()}/v1/notifications/verify-webhook-signature`, {
    method: "POST",
    headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
    body: verifyBody,
  });
  const verdict = verify.ok ? ((await verify.json()) as { verification_status?: string }).verification_status : null;
  if (verdict !== "SUCCESS") {
    logger.warn("Webhook signature rejected", { status: verify.status });
    res.status(400).end();
    return;
  }
  const event = req.body;
  const type = event?.event_type as string | undefined;
  try {
    if (type === "PAYMENT.CAPTURE.COMPLETED") {
      const orderId = event.resource?.supplementary_data?.related_ids?.order_id;
      if (validOrderId(orderId)) {
        const { status, json: order } = await paypal(`/v2/checkout/orders/${orderId}`, { method: "GET" });
        const uid = order?.purchase_units?.[0]?.custom_id;
        if (status < 300 && typeof uid === "string") {
          const check = checkCapturedOrder(order, uid);
          if (check.ok && check.captureId) await recordPaid(orderId, uid, check.captureId, check.payerEmail, "webhook");
        }
      }
    } else if (type === "PAYMENT.CAPTURE.REFUNDED" || type === "PAYMENT.CAPTURE.REVERSED") {
      const captureId = captureIdFromEvent(event);
      if (captureId) {
        const hits = await db.collection("payments").where("captureId", "==", captureId).limit(1).get();
        for (const pay of hits.docs) {
          const uid = pay.get("uid") as string;
          await pay.ref.set({ status: type === "PAYMENT.CAPTURE.REFUNDED" ? "REFUNDED" : "REVERSED", endedAt: FieldValue.serverTimestamp() }, { merge: true });
          await db.doc(`entitlements/${uid}`).set({ status: "revoked", revokedAt: FieldValue.serverTimestamp() }, { merge: true });
        }
      }
    }
  } catch (e) {
    logger.error("Webhook handling failed", { type, error: String(e) });
    res.status(500).end(); // PayPal retries later.
    return;
  }
  res.status(200).end();
});

// ---------------------------------------------------------------- admin

/** Adds or removes a Google email from the list of users who never pay. */
export const adminSetExempt = onCall(async (request) => {
  const admin = requireAdmin(request);
  const email = normalizeEmail(request.data?.email);
  if (!email) throw new HttpsError("invalid-argument", "email");
  const ref = db.doc(`exempt/${email}`);
  if (request.data?.exempt === false) await ref.delete();
  else await ref.set({ addedBy: admin.email, addedAt: FieldValue.serverTimestamp() });
  return { ok: true };
});

/** Frees the phone slots of an account, for someone who changed phone. */
export const adminResetDevices = onCall(async (request) => {
  requireAdmin(request);
  const email = normalizeEmail(request.data?.email);
  if (!email) throw new HttpsError("invalid-argument", "email");
  const users = await db.collection("users").where("email", "==", email).get();
  await Promise.all(users.docs.map((u) => u.ref.set({ devices: [] }, { merge: true })));
  return { ok: true, accounts: users.size };
});

const ts = (v: unknown) => (v instanceof Timestamp ? v.toDate() : null);

/** The whole register as one CSV text: installs, accounts, payments, exempt users. */
export const exportRegistry = onCall(async (request) => {
  requireAdmin(request);
  const [installs, users, payments, exempt, ents] = await Promise.all([
    db.collection("installs").orderBy("firstSeen", "desc").limit(5000).get(),
    db.collection("users").get(),
    db.collection("payments").get(),
    db.collection("exempt").get(),
    db.collection("entitlements").get(),
  ]);
  const status = new Map(ents.docs.map((d) => [d.id, d.get("status") as string]));
  const exemptSet = new Set(exempt.docs.map((d) => d.id));
  const rows: unknown[][] = [];
  rows.push(["ACCOUNT"]);
  rows.push(["email", "nome", "primo accesso", "ultimo accesso", "telefoni", "stato"]);
  for (const u of users.docs) {
    const email = u.get("email") as string;
    rows.push([email, u.get("name"), ts(u.get("firstSeen")), ts(u.get("lastSeen")),
      ((u.get("devices") as string[] | undefined) ?? []).length,
      exemptSet.has(email) ? "esente" : (status.get(u.id) === "paid" ? "pagato" : (status.get(u.id) ?? "bloccato"))]);
  }
  rows.push([]);
  rows.push(["PAGAMENTI"]);
  rows.push(["ordine", "email", "email PayPal", "importo", "valuta", "stato", "creato", "pagato"]);
  for (const p of payments.docs) {
    rows.push([p.id, p.get("email"), p.get("payerEmail"), p.get("amount"), p.get("currency"), p.get("status"),
      ts(p.get("createdAt")), ts(p.get("paidAt"))]);
  }
  rows.push([]);
  rows.push(["ESENTI"]);
  rows.push(["email", "aggiunto"]);
  for (const e of exempt.docs) rows.push([e.id, ts(e.get("addedAt"))]);
  rows.push([]);
  rows.push(["INSTALLAZIONI"]);
  rows.push(["codice", "primo avvio", "ultimo avvio", "versione", "telefono", "android", "email"]);
  for (const i of installs.docs) {
    rows.push([i.id, ts(i.get("firstSeen")), ts(i.get("lastSeen")), i.get("appVersion"), i.get("model"), i.get("android"), i.get("email")]);
  }
  return {
    csv: csv(rows),
    installs: installs.size,
    accounts: users.size,
    paid: [...status.values()].filter((s) => s === "paid").length,
  };
});
