const crypto = require("node:crypto");
const fs = require("node:fs");
const path = require("node:path");

const TRIAL_DAYS = 15;
const LICENSE_PUBLIC_KEY = `-----BEGIN PUBLIC KEY-----
MCowBQYDK2VwAyEAlibNBoqQu5KIhwMj7EGZWhOq/yIV8XRnQhEsLL1jORs=
-----END PUBLIC KEY-----`;
const LICENSE_STATE_VERSION = 2;

function createLicenseManager({ getUserDataPath, now = () => new Date(), safeStorage = null }) {
  function licenseFilePath() {
    return path.join(getUserDataPath(), "license.json");
  }

  function readLicenseState() {
    const filePath = licenseFilePath();
    if (!fs.existsSync(filePath)) {
      return null;
    }
    try {
      const document = JSON.parse(fs.readFileSync(filePath, "utf8"));
      if (isEncryptedStateDocument(document)) {
        return decryptLicenseState(document);
      }
      return document;
    } catch {
      return null;
    }
  }

  function readLicenseStateDocument() {
    const filePath = licenseFilePath();
    if (!fs.existsSync(filePath)) {
      return null;
    }
    try {
      return JSON.parse(fs.readFileSync(filePath, "utf8"));
    } catch {
      return null;
    }
  }

  function writeLicenseState(state) {
    const filePath = licenseFilePath();
    fs.mkdirSync(path.dirname(filePath), { recursive: true });
    fs.writeFileSync(filePath, serializeLicenseState(state));
  }

  function serializeLicenseState(state) {
    const plaintext = JSON.stringify(state);
    if (!canEncryptState()) {
      return JSON.stringify(state, null, 2);
    }
    return JSON.stringify({
      version: LICENSE_STATE_VERSION,
      encrypted: true,
      algorithm: "electron-safeStorage",
      data: safeStorage.encryptString(plaintext).toString("base64")
    }, null, 2);
  }

  function decryptLicenseState(document) {
    if (!canDecryptState()) {
      return null;
    }
    const encrypted = Buffer.from(document.data, "base64");
    return JSON.parse(safeStorage.decryptString(encrypted));
  }

  function isEncryptedStateDocument(document) {
    return document?.version === LICENSE_STATE_VERSION
      && document.encrypted === true
      && document.algorithm === "electron-safeStorage"
      && typeof document.data === "string";
  }

  function canEncryptState() {
    return safeStorage
      && typeof safeStorage.isEncryptionAvailable === "function"
      && safeStorage.isEncryptionAvailable()
      && typeof safeStorage.encryptString === "function";
  }

  function canDecryptState() {
    return safeStorage
      && typeof safeStorage.decryptString === "function";
  }

  function publicLicenseStatus() {
    const state = readLicenseState();
    if (!state) {
      return emptyStatus("NOT_STARTED", false);
    }
    migratePlaintextStateIfNeeded();
    if (state.status === "ACTIVE") {
      const storedLicenseResult = verifyStoredLicenseState(state, { now: now() });
      if (!storedLicenseResult.valid) {
        return emptyStatus("LICENSE_INVALID", false);
      }
      const license = state.license || {};
      if (isExpired(license.expiresAt, now())) {
        return {
          ...baseStatus("LICENSE_EXPIRED", false, state),
          licenseCustomer: license.customer || null,
          licenseEmail: license.email || null,
          licensePlan: license.plan || null,
          licenseExpiresAt: license.expiresAt || null
        };
      }
      return {
        ...baseStatus("ACTIVE", true, state),
        licenseCustomer: license.customer || null,
        licenseEmail: license.email || null,
        licensePlan: license.plan || null,
        licenseExpiresAt: license.expiresAt || null
      };
    }

    const expiresAt = state.trialExpiresAt ? new Date(`${state.trialExpiresAt}T00:00:00`) : null;
    const remainingMs = expiresAt ? expiresAt.getTime() - todayStartMs(now()) : -1;
    const daysRemaining = Math.max(0, Math.floor(remainingMs / 86400000) + 1);
    const activeTrial = Boolean(expiresAt) && remainingMs >= 0;
    return {
      ...baseStatus(activeTrial ? "TRIAL_ACTIVE" : "TRIAL_EXPIRED", activeTrial, state),
      daysRemaining
    };
  }

  function startTrial() {
    const existing = readLicenseState();
    if (existing) {
      return publicLicenseStatus();
    }
    const start = now();
    const expires = addDays(start, TRIAL_DAYS - 1);
    writeLicenseState({
      status: "TRIAL",
      trialStartedAt: formatDate(start),
      trialExpiresAt: formatDate(expires),
      createdAt: now().toISOString()
    });
    return publicLicenseStatus();
  }

  function activateWithLicenseFile(licenseText) {
    const result = verifyLicenseDocument(licenseText, { now: now() });
    if (!result.valid) {
      return {
        ok: false,
        status: publicLicenseStatus(),
        message: result.message
      };
    }
    const existing = readLicenseState() || {};
    writeLicenseState({
      ...existing,
      status: "ACTIVE",
      license: result.license,
      licenseDocument: result.document,
      activatedAt: now().toISOString()
    });
    return {
      ok: true,
      status: publicLicenseStatus(),
      message: `Activation successful for ${result.license.customer}.`
    };
  }

  return {
    publicLicenseStatus,
    startTrial,
    activateWithLicenseFile,
    readLicenseState,
    licenseFilePath
  };

  function migratePlaintextStateIfNeeded() {
    const document = readLicenseStateDocument();
    if (document && !isEncryptedStateDocument(document) && canEncryptState()) {
      writeLicenseState(document);
    }
  }
}

function verifyLicenseDocument(licenseText, { now = new Date() } = {}) {
  let document;
  try {
    document = JSON.parse(licenseText);
  } catch {
    return invalid("License file is not valid JSON.");
  }

  const payload = document?.payload;
  const signature = document?.signature;
  if (!payload || typeof payload !== "object" || typeof signature !== "string") {
    return invalid("License file is missing payload or signature.");
  }
  if (document.version !== 1 || payload.product !== "Collectify") {
    return invalid("License file is not for this Collectify version.");
  }
  if (!payload.licenseId || !payload.customer || !payload.email || !payload.issuedAt) {
    return invalid("License file is missing required customer details.");
  }
  if (!looksLikeEmail(payload.email)) {
    return invalid("License file customer email is invalid.");
  }
  if (payload.expiresAt && !isIsoDate(payload.expiresAt)) {
    return invalid("License expiry date is invalid.");
  }
  if (isExpired(payload.expiresAt, now)) {
    return invalid("License file has expired.");
  }

  const ok = crypto.verify(
    null,
    Buffer.from(canonicalJson(payload), "utf8"),
    crypto.createPublicKey(LICENSE_PUBLIC_KEY),
    Buffer.from(signature, "base64url")
  );
  if (!ok) {
    return invalid("License file signature is invalid.");
  }

  return {
    valid: true,
    document: {
      version: document.version,
      payload,
      signature
    },
    license: {
      licenseId: String(payload.licenseId),
      customer: String(payload.customer),
      email: String(payload.email),
      plan: payload.plan ? String(payload.plan) : "STANDARD",
      issuedAt: String(payload.issuedAt),
      expiresAt: payload.expiresAt ? String(payload.expiresAt) : null
    }
  };
}

function invalid(message) {
  return { valid: false, message };
}

function verifyStoredLicenseState(state, { now = new Date() } = {}) {
  if (!state?.licenseDocument) {
    return invalid("Stored license is missing signed document.");
  }
  const result = verifyLicenseDocument(JSON.stringify(state.licenseDocument), { now });
  if (!result.valid) {
    return result;
  }
  const storedLicense = state.license || {};
  const signedLicense = result.license;
  if (String(storedLicense.licenseId || "") !== signedLicense.licenseId
      || String(storedLicense.customer || "") !== signedLicense.customer
      || String(storedLicense.email || "") !== signedLicense.email
      || String(storedLicense.plan || "STANDARD") !== signedLicense.plan
      || String(storedLicense.issuedAt || "") !== signedLicense.issuedAt
      || (storedLicense.expiresAt || null) !== signedLicense.expiresAt) {
    return invalid("Stored license details do not match the signed document.");
  }
  return { valid: true, license: signedLicense };
}

function emptyStatus(status, allowed) {
  return {
    status,
    allowed,
    trialStartedAt: null,
    trialExpiresAt: null,
    daysRemaining: status === "ACTIVE" ? null : 0,
    licenseCustomer: null,
    licenseEmail: null,
    licensePlan: null,
    licenseExpiresAt: null
  };
}

function baseStatus(status, allowed, state) {
  return {
    status,
    allowed,
    trialStartedAt: state.trialStartedAt || null,
    trialExpiresAt: state.trialExpiresAt || null,
    daysRemaining: status === "ACTIVE" ? null : 0,
    licenseCustomer: null,
    licenseEmail: null,
    licensePlan: null,
    licenseExpiresAt: null
  };
}

function todayStartMs(date) {
  const value = new Date(date);
  return new Date(value.getFullYear(), value.getMonth(), value.getDate()).getTime();
}

function addDays(date, days) {
  const result = new Date(date);
  result.setDate(result.getDate() + days);
  return result;
}

function formatDate(date) {
  return date.toISOString().slice(0, 10);
}

function isIsoDate(value) {
  return typeof value === "string" && /^\d{4}-\d{2}-\d{2}$/.test(value) && !Number.isNaN(new Date(`${value}T00:00:00`).getTime());
}

function isExpired(expiresAt, now) {
  if (!expiresAt) {
    return false;
  }
  if (!isIsoDate(expiresAt)) {
    return true;
  }
  return expiresAt < formatDate(now);
}

function looksLikeEmail(value) {
  return typeof value === "string" && /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value.trim());
}

function canonicalJson(value) {
  if (value === null || typeof value !== "object") {
    return JSON.stringify(value);
  }
  if (Array.isArray(value)) {
    return `[${value.map(canonicalJson).join(",")}]`;
  }
  return `{${Object.keys(value)
    .sort()
    .map((key) => `${JSON.stringify(key)}:${canonicalJson(value[key])}`)
    .join(",")}}`;
}

module.exports = {
  LICENSE_PUBLIC_KEY,
  canonicalJson,
  createLicenseManager,
  verifyLicenseDocument,
  verifyStoredLicenseState
};
