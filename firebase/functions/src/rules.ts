/**
 * Pure rules for the paid layouts (Giradischi, Auralis). No Firebase or network here, so
 * every decision can be tested on its own (see rules.test.ts).
 */

export const PRICE_VALUE = "5.00";
export const PRICE_CURRENCY = "EUR";
/** How many phones one Google account may unlock. */
export const MAX_DEVICES = 2;

/** Android packages allowed to receive the PayPal return link. */
export const ALLOWED_PACKAGES = ["com.music.rechord", "com.rechord.preview"] as const;

export type Access = "exempt" | "paid" | "locked" | "device_limit";

/**
 * Every paid layout, each unlocked on its own. "giradischi" came first: its
 * payments and entitlements from before products existed carry no product.
 */
export const PRODUCTS = ["giradischi", "auralis", "televisore"] as const;
export type Product = typeof PRODUCTS[number];
export const DEFAULT_PRODUCT: Product = "giradischi";

export const PRODUCT_TITLES: Record<Product, string> = {
  giradischi: "Giradischi",
  auralis: "Auralis",
  televisore: "Televisore",
};

/** The product an app asks for; older apps send none and mean the Giradischi. */
export function validProduct(value: unknown): Product {
  return (PRODUCTS as readonly string[]).includes(value as string) ? (value as Product) : DEFAULT_PRODUCT;
}

/**
 * The entitlement status of one product in an `entitlements/{uid}` document.
 * The Giradischi also reads the document's top-level `status`, written before
 * products existed.
 */
// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function entitlementStatusFor(doc: any, product: Product): string | undefined {
  const own = doc?.products?.[product]?.status;
  if (typeof own === "string") return own;
  if (product === DEFAULT_PRODUCT && typeof doc?.status === "string") return doc.status;
  return undefined;
}

/** PayPal `custom_id` for an order: the uid, then the product after a "|". */
export function customIdFor(uid: string, product: Product): string {
  return product === DEFAULT_PRODUCT ? uid : `${uid}|${product}`;
}

/** Splits a `custom_id`; a bare uid is a Giradischi order from before products. */
export function parseCustomId(value: unknown): { uid: string; product: Product } | null {
  if (typeof value !== "string" || value.length === 0) return null;
  const bar = value.indexOf("|");
  if (bar < 0) return { uid: value, product: DEFAULT_PRODUCT };
  const uid = value.slice(0, bar);
  const product = value.slice(bar + 1);
  if (!uid || !(PRODUCTS as readonly string[]).includes(product)) return null;
  return { uid, product: product as Product };
}

export function normalizeEmail(value: unknown): string | null {
  if (typeof value !== "string") return null;
  const email = value.trim().toLowerCase();
  if (email.length < 3 || email.length > 254) return null;
  if (!/^[^\s@/]+@[^\s@/]+\.[^\s@/]+$/.test(email)) return null;
  return email;
}

const INSTALL_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

export function validInstallId(value: unknown): value is string {
  return typeof value === "string" && INSTALL_ID.test(value);
}

/** Trims free text coming from the app to a safe, bounded string. */
export function shortText(value: unknown, max = 80): string {
  if (typeof value !== "string") return "";
  return value.replace(/[\u0000-\u001f]/g, " ").trim().slice(0, max);
}

export function validOrderId(value: unknown): value is string {
  return typeof value === "string" && /^[A-Z0-9]{5,40}$/.test(value);
}

export function allowedPackage(value: unknown): string {
  return (ALLOWED_PACKAGES as readonly string[]).includes(value as string)
    ? (value as string)
    : ALLOWED_PACKAGES[0];
}

/**
 * Adds [installId] to the account's phones when there is room.
 * Returns the new list, or null when the account already has
 * [MAX_DEVICES] other phones.
 */
export function addDevice(devices: readonly string[], installId: string): string[] | null {
  if (devices.includes(installId)) return [...devices];
  if (devices.length >= MAX_DEVICES) return null;
  return [...devices, installId];
}

export function decideAccess(input: {
  exempt: boolean;
  entitlementStatus: string | undefined;
  devices: readonly string[];
  installId: string | null;
}): Access {
  if (input.exempt) return "exempt";
  if (input.entitlementStatus !== "paid") return "locked";
  if (input.installId != null && !input.devices.includes(input.installId)) {
    return input.devices.length >= MAX_DEVICES ? "device_limit" : "paid";
  }
  return "paid";
}

export interface CaptureCheck {
  ok: boolean;
  pending: boolean;
  captureId?: string;
  payerEmail?: string;
  reason?: string;
}

/**
 * Checks a PayPal order (Orders v2 JSON) after capture: it must belong to
 * [uid] and [product], be fully captured, and be exactly the price.
 */
// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function checkCapturedOrder(order: any, uid: string, product: Product = DEFAULT_PRODUCT): CaptureCheck {
  const unit = order?.purchase_units?.[0];
  if (!unit) return { ok: false, pending: false, reason: "no_unit" };
  const owner = parseCustomId(unit.custom_id);
  if (owner?.uid !== uid) return { ok: false, pending: false, reason: "wrong_user" };
  if (owner.product !== product) return { ok: false, pending: false, reason: "wrong_product" };
  const capture = unit.payments?.captures?.[0];
  if (!capture) return { ok: false, pending: order?.status === "APPROVED", reason: "no_capture" };
  const amount = capture.amount ?? unit.amount;
  if (amount?.currency_code !== PRICE_CURRENCY || amount?.value !== PRICE_VALUE) {
    return { ok: false, pending: false, reason: "wrong_amount" };
  }
  if (capture.status === "PENDING") return { ok: false, pending: true, captureId: capture.id, reason: "pending" };
  if (capture.status !== "COMPLETED") return { ok: false, pending: false, reason: `status_${capture.status}` };
  return {
    ok: true,
    pending: false,
    captureId: capture.id,
    payerEmail: normalizeEmail(order?.payer?.email_address) ?? undefined,
  };
}

/** The capture id a refund or reversal webhook event is about. */
// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function captureIdFromEvent(event: any): string | null {
  const resource = event?.resource;
  if (!resource) return null;
  // A refund-shaped resource has its own id and links up to its capture.
  const up = (resource.links ?? []).find((l: { rel?: string }) => l?.rel === "up");
  const match = typeof up?.href === "string" ? up.href.match(/\/captures\/([A-Z0-9]+)/) : null;
  if (match) return match[1];
  // Otherwise the resource is the capture itself, except in a refund event.
  if (event.event_type === "PAYMENT.CAPTURE.REFUNDED") return null;
  return typeof resource.id === "string" ? resource.id : null;
}

/**
 * Whether a payment may still turn into an unlock. A refunded or reversed one
 * never does again: PayPal can go on showing its capture as completed.
 */
export function canStillUnlock(paymentStatus: unknown): boolean {
  return paymentStatus !== "COMPLETED" && paymentStatus !== "REFUNDED" && paymentStatus !== "REVERSED";
}

export function csvCell(value: unknown): string {
  if (value == null) return "";
  let text = value instanceof Date ? value.toISOString() : String(value);
  // Spreadsheet apps run cells that start with these as formulas.
  if (/^[=+\-@\t\r]/.test(text)) text = `'${text}`;
  return /[",\n\r]/.test(text) ? `"${text.replace(/"/g, '""')}"` : text;
}

export function csv(rows: unknown[][]): string {
  return rows.map((row) => row.map(csvCell).join(",")).join("\n") + "\n";
}

export function escapeHtml(text: string): string {
  return text.replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c]!);
}
