import { test } from "node:test";
import assert from "node:assert/strict";
import {
  addDevice, allowedPackage, canStillUnlock, captureIdFromEvent, checkCapturedOrder, csvCell, customIdFor, decideAccess, entitlementStatusFor,
  normalizeEmail, parseCustomId, validInstallId, validProduct,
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
  assert.equal(captureIdFromEvent({ event_type: "PAYMENT.CAPTURE.REVERSED", resource: { id: "REF1", links: [{ rel: "up", href: "https://x/v2/payments/captures/ABC123" }] } }), "ABC123");
  assert.equal(captureIdFromEvent({ event_type: "PAYMENT.CAPTURE.REVERSED", resource: { id: "Z9", links: [{ rel: "up", href: "https://x/v2/checkout/orders/O1" }] } }), "Z9");
  assert.equal(captureIdFromEvent({ event_type: "PAYMENT.CAPTURE.REFUNDED", resource: { id: "REF1" } }), null);
});
test("a payment that was given back never unlocks again", () => {
  assert.equal(canStillUnlock(undefined), true);
  assert.equal(canStillUnlock("CREATED"), true);
  assert.equal(canStillUnlock("PENDING"), true);
  assert.equal(canStillUnlock("COMPLETED"), false);
  assert.equal(canStillUnlock("REFUNDED"), false);
  assert.equal(canStillUnlock("REVERSED"), false);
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
test("each layout is its own product", () => {
  assert.equal(validProduct(undefined), "giradischi");
  assert.equal(validProduct("auralis"), "auralis");
  assert.equal(validProduct("evil"), "giradischi");
  assert.equal(validProduct("televisore"), "televisore");
  assert.equal(entitlementStatusFor({ status: "paid", products: { auralis: { status: "paid" } } }, "televisore"), undefined);
  assert.equal(entitlementStatusFor({ products: { televisore: { status: "paid" } } }, "televisore"), "paid");
  assert.equal(entitlementStatusFor({ status: "paid" }, "giradischi"), "paid");
  assert.equal(entitlementStatusFor({ status: "paid" }, "auralis"), undefined);
  assert.equal(entitlementStatusFor({ status: "paid", products: { auralis: { status: "paid" } } }, "auralis"), "paid");
  assert.equal(entitlementStatusFor({ status: "paid", products: { giradischi: { status: "revoked" } } }, "giradischi"), "revoked");
  assert.equal(entitlementStatusFor(undefined, "giradischi"), undefined);
});
test("custom_id carries the product, old orders are the Giradischi", () => {
  assert.equal(customIdFor("u1", "giradischi"), "u1");
  assert.equal(customIdFor("u1", "auralis"), "u1|auralis");
  assert.deepEqual(parseCustomId("u1"), { uid: "u1", product: "giradischi" });
  assert.deepEqual(parseCustomId("u1|auralis"), { uid: "u1", product: "auralis" });
  assert.equal(parseCustomId("u1|nope"), null);
  assert.equal(parseCustomId(""), null);
  assert.equal(checkCapturedOrder(order({ custom_id: "u1|auralis" }), "u1", "auralis").ok, true);
  assert.equal(checkCapturedOrder(order({ custom_id: "u1|auralis" }), "u1", "giradischi").reason, "wrong_product");
  assert.equal(checkCapturedOrder(order(), "u1", "auralis").reason, "wrong_product");
  assert.deepEqual(parseCustomId("u1|televisore"), { uid: "u1", product: "televisore" });
  assert.equal(checkCapturedOrder(order({ custom_id: "u1|televisore" }), "u1", "televisore").ok, true);
});
