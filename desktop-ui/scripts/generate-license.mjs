import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";

const PRIVATE_KEY = `-----BEGIN PRIVATE KEY-----
MC4CAQAwBQYDK2VwBCIEIDdlxrh4phxcWSnr76NcKLBDY5Qiw+kG4OE+jZAMPDf6
-----END PRIVATE KEY-----`;

const args = parseArgs(process.argv.slice(2));
const customer = args.customer || args.name;
const email = args.email;
const plan = args.plan || "STANDARD";
const expiresAt = args.expires || args.expiresAt || null;
const out = args.out || "sample.collectify-license";

if (!customer || !email) {
  console.error("Usage: node scripts/generate-license.mjs --customer \"Customer Name\" --email customer@example.com [--plan PRO] [--expires 2027-04-30] [--out license.collectify-license]");
  process.exit(1);
}

if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) {
  console.error("Customer email must be valid.");
  process.exit(1);
}

if (expiresAt && !/^\d{4}-\d{2}-\d{2}$/.test(expiresAt)) {
  console.error("Expiry date must use yyyy-MM-dd format.");
  process.exit(1);
}

const payload = {
  product: "Collectify",
  licenseId: crypto.randomUUID(),
  customer,
  email,
  plan,
  issuedAt: new Date().toISOString().slice(0, 10),
  expiresAt
};

const signature = crypto
  .sign(null, Buffer.from(canonicalJson(payload), "utf8"), crypto.createPrivateKey(PRIVATE_KEY))
  .toString("base64url");

const license = {
  version: 1,
  payload,
  signature
};

const outPath = path.resolve(out);
fs.mkdirSync(path.dirname(outPath), { recursive: true });
fs.writeFileSync(outPath, JSON.stringify(license, null, 2));
console.log(`Wrote license file: ${outPath}`);

function parseArgs(values) {
  const parsed = {};
  for (let i = 0; i < values.length; i++) {
    const item = values[i];
    if (!item.startsWith("--")) {
      continue;
    }
    const key = item.slice(2);
    const next = values[i + 1];
    if (!next || next.startsWith("--")) {
      parsed[key] = "true";
    } else {
      parsed[key] = next;
      i++;
    }
  }
  return parsed;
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
