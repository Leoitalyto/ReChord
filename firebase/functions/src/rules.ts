/**
 * Pure rules for the Giradischi unlock. No Firebase or network here, so
 * every decision can be tested on its own (see rules.test.ts).
 */

export const PRICE_VALUE = "5.00";
export const PRICE_CURRENCY = "EUR";
/** How many phones one Google account may unlock. */
export const MAX_DEVICES = 2;

/** Android packages allowed to receive the PayPal return link. */
export const ALLOWED_PACKAGES = ["com.music.rechord", "com.rechord.preview"] as const;

export type Access = "exempt" | "paid" | "locked" | "device_limit";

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
 * [uid], be fully captured, and be exactly the Giradischi price.
 */
// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function checkCapturedOrder(order: any, uid: string): CaptureCheck {
  const unit = order?.purchase_units?.[0];
  if (!unit) return { ok: false, pending: false, reason: "no_unit" };
  if (unit.custom_id !== uid) return { ok: false, pending: false, reason: "wrong_user" };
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
  if (event.event_type === "PAYMENT.CAPTURE.REVERSED" || event.event_type === "PAYMENT.CAPTURE.COMPLETED") {
    return typeof resource.id === "string" ? resource.id : null;
  }
  const up = (resource.links ?? []).find((l: { rel?: string }) => l?.rel === "up");
  const match = typeof up?.href === "string" ? up.href.match(/\/captures\/([A-Z0-9]+)/) : null;
  return match ? match[1] : null;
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
