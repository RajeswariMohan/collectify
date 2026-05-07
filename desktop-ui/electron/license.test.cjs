const crypto = require("node:crypto");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const test = require("node:test");
const assert = require("node:assert/strict");
const { canonicalJson, createLicenseManager, verifyLicenseDocument, verifyStoredLicenseState } = require("./license.cjs");

const PRIVATE_KEY = `-----BEGIN PRIVATE KEY-----
MC4CAQAwBQYDK2VwBCIEIDdlxrh4phxcWSnr76NcKLBDY5Qiw+kG4OE+jZAMPDf6
-----END PRIVATE KEY-----`;

test("verifies a valid signed Collectify license file", () => {
  const licenseText = signedLicense({
    customer: "Sample Customer",
    email: "customer@example.com",
    expiresAt: "2027-04-30"
  });

  const result = verifyLicenseDocument(licenseText, { now: new Date("2026-04-30T00:00:00") });

  assert.equal(result.valid, true);
  assert.equal(result.license.customer, "Sample Customer");
  assert.equal(result.license.email, "customer@example.com");
  assert.equal(result.license.plan, "STANDARD");
});

test("rejects a tampered license payload", () => {
  const license = JSON.parse(signedLicense({ customer: "Sample Customer", email: "customer@example.com" }));
  license.payload.customer = "Tampered Customer";

  const result = verifyLicenseDocument(JSON.stringify(license), { now: new Date("2026-04-30T00:00:00") });

  assert.equal(result.valid, false);
  assert.equal(result.message, "License file signature is invalid.");
});

test("rejects an expired license", () => {
  const licenseText = signedLicense({
    customer: "Expired Customer",
    email: "expired@example.com",
    expiresAt: "2026-01-01"
  });

  const result = verifyLicenseDocument(licenseText, { now: new Date("2026-04-30T00:00:00") });

  assert.equal(result.valid, false);
  assert.equal(result.message, "License file has expired.");
});

test("rejects malformed license JSON", () => {
  const result = verifyLicenseDocument("{bad json", { now: new Date("2026-04-30T00:00:00") });

  assert.equal(result.valid, false);
  assert.equal(result.message, "License file is not valid JSON.");
});

test("activates and persists a valid license file", () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "collectify-license-test-"));
  const manager = createLicenseManager({
    getUserDataPath: () => dir,
    now: () => new Date("2026-04-30T00:00:00")
  });

  const result = manager.activateWithLicenseFile(signedLicense({
    customer: "Persisted Customer",
    email: "persisted@example.com",
    plan: "PRO",
    expiresAt: "2027-04-30"
  }));

  assert.equal(result.ok, true);
  assert.equal(result.status.status, "ACTIVE");
  assert.equal(result.status.allowed, true);
  assert.equal(result.status.licenseCustomer, "Persisted Customer");
  assert.equal(manager.readLicenseState().license.plan, "PRO");
});

test("encrypts persisted license state when safe storage is available", () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "collectify-license-test-"));
  const safeStorage = {
    isEncryptionAvailable: () => true,
    encryptString: (value) => Buffer.from([...value].reverse().join(""), "utf8"),
    decryptString: (value) => [...value.toString("utf8")].reverse().join("")
  };
  const manager = createLicenseManager({
    getUserDataPath: () => dir,
    now: () => new Date("2026-04-30T00:00:00"),
    safeStorage
  });

  const result = manager.activateWithLicenseFile(signedLicense({
    customer: "Encrypted Customer",
    email: "encrypted@example.com",
    expiresAt: "2027-04-30"
  }));
  const storedText = fs.readFileSync(manager.licenseFilePath(), "utf8");
  const storedDocument = JSON.parse(storedText);

  assert.equal(result.ok, true);
  assert.equal(storedDocument.encrypted, true);
  assert.equal(storedDocument.algorithm, "electron-safeStorage");
  assert.equal(storedText.includes("Encrypted Customer"), false);
  assert.equal(manager.readLicenseState().license.customer, "Encrypted Customer");
});

test("rejects stored active license when signed document is missing", () => {
  const result = verifyStoredLicenseState({
    status: "ACTIVE",
    license: {
      licenseId: "test-license-001",
      customer: "Tampered Customer",
      email: "customer@example.com",
      plan: "STANDARD",
      issuedAt: "2026-04-30",
      expiresAt: null
    }
  }, { now: new Date("2026-04-30T00:00:00") });

  assert.equal(result.valid, false);
  assert.equal(result.message, "Stored license is missing signed document.");
});

test("rejects stored active license when details differ from signed document", () => {
  const licenseDocument = JSON.parse(signedLicense({
    customer: "Signed Customer",
    email: "customer@example.com"
  }));
  const result = verifyStoredLicenseState({
    status: "ACTIVE",
    licenseDocument,
    license: {
      licenseId: "test-license-001",
      customer: "Tampered Customer",
      email: "customer@example.com",
      plan: "STANDARD",
      issuedAt: "2026-04-30",
      expiresAt: null
    }
  }, { now: new Date("2026-04-30T00:00:00") });

  assert.equal(result.valid, false);
  assert.equal(result.message, "Stored license details do not match the signed document.");
});

function signedLicense(overrides = {}) {
  const payload = {
    product: "Collectify",
    licenseId: "test-license-001",
    customer: "Sample Customer",
    email: "customer@example.com",
    plan: "STANDARD",
    issuedAt: "2026-04-30",
    expiresAt: null,
    ...overrides
  };
  const signature = crypto
    .sign(null, Buffer.from(canonicalJson(payload), "utf8"), crypto.createPrivateKey(PRIVATE_KEY))
    .toString("base64url");
  return JSON.stringify({ version: 1, payload, signature });
}
