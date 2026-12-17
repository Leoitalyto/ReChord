import { test } from "node:test";
import assert from "node:assert/strict";
import {
  addDevice, allowedPackage, captureIdFromEvent, checkCapturedOrder, csvCell, decideAccess, normalizeEmail, validInstallId,
} from "./rules";

const order = (over: Record<string, unknown> = {}) => ({
  status: "COMPLETED",
  payer: { email_address: "Buyer@Example.com" },
  purchase_units: [{
    custom_id: "u1",
    amount: { currency_code: "EUR", value: "5.00" },
    payments: { captures: [{ id: "CAP1", status: "COMPLETED", amount: { currency_code: "EUR", value: "5.00" } }] },
    ...over,
  }],
});

test("exempt always wins", () => {
  assert.equal(decideAccess({ exempt: true, entitlementStatus: undefined, devices: [], installId: "x" }), "exempt");
});
test("not paid is locked, revoked is locked", () => {
  assert.equal(decideAccess({ exempt: false, entitlementStatus: undefined, devices: [], installId: null }), "locked");
  assert.equal(decideAccess({ exempt: false, entitlementStatus: "revoked", devices: ["a"], installId: "a" }), "locked");
});
test("paid on a third phone is device_limit", () => {
  assert.equal(decideAccess({ exempt: false, entitlementStatus: "paid", devices: ["a", "b"], installId: "a" }), "paid");
  assert.equal(decideAccess({ exempt: false, entitlementStatus: "paid", devices: ["a", "b"], installId: "c" }), "device_limit");
});
test("addDevice stops at two", () => {
  assert.deepEqual(addDevice([], "a"), ["a"]);
  assert.deepEqual(addDevice(["a"], "a"), ["a"]);
  assert.deepEqual(addDevice(["a"], "b"), ["a", "b"]);
  assert.equal(addDevice(["a", "b"], "c"), null);
});
test("capture checks owner, amount and status", () => {
  assert.equal(checkCapturedOrder(order(), "u1").ok, true);
  assert.equal(checkCapturedOrder(order(), "u1").payerEmail, "buyer@example.com");
  assert.equal(checkCapturedOrder(order(), "u2").reason, "wrong_user");
  assert.equal(checkCapturedOrder(order({ payments: { captures: [{ id: "C", status: "COMPLETED", amount: { currency_code: "EUR", value: "0.01" } }] } }), "u1").reason, "wrong_amount");
  assert.equal(checkCapturedOrder(order({ payments: { captures: [{ id: "C", status: "PENDING", amount: { currency_code: "EUR", value: "5.00" } }] } }), "u1").pending, true);
});
test("refund event finds capture id", () => {
  assert.equal(captureIdFromEvent({ event_type: "PAYMENT.CAPTURE.REFUNDED", resource: { links: [{ rel: "up", href: "https://x/v2/payments/captures/ABC123" }] } }), "ABC123");
  assert.equal(captureIdFromEvent({ event_type: "PAYMENT.CAPTURE.REVERSED", resource: { id: "Z9" } }), "Z9");
});
test("inputs are cleaned", () => {
  assert.equal(normalizeEmail(" A@B.it "), "a@b.it");
  assert.equal(normalizeEmail("a/b@c.it"), null);
  assert.equal(validInstallId("123e4567-e89b-12d3-a456-426614174000"), true);
  assert.equal(validInstallId("../x"), false);
  assert.equal(allowedPackage("evil.app"), "com.music.rechord");
  assert.equal(csvCell("=SUM(1)"), "'=SUM(1)");
  assert.equal(csvCell('a,"b"'), '"a,""b"""');
});
