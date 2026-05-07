import JSZip from "jszip";

/** Must stay aligned with `BatchUploadService.SUPPORTED_INVOICE_EXTENSIONS` on the backend. */
export const SUPPORTED_INVOICE_EXTENSIONS = new Set([
  "pdf",
  "jpg",
  "jpeg",
  "png",
  "webp",
  "tif",
  "tiff"
]);

const MAX_ZIP_BYTES = 512 * 1024 * 1024;
const MAX_INVOICE_FILES = 2000;

export type BatchZipValidationResult =
  | { ok: true; supportedFileCount: number }
  | { ok: false; message: string; invalidEntries?: string[]; totalInvalid?: number };

const MAX_INVALID_SAMPLE = 50;

/** Formats API or client-side ZIP rejection for display (alert or dialog). */
export function formatZipRejectionForAlert(
  message: string,
  invalidEntries?: string[],
  totalInvalid?: number
): string {
  if (!invalidEntries?.length) {
    return message;
  }
  const total = totalInvalid ?? invalidEntries.length;
  const lines = invalidEntries.map((e) => `  • ${e}`).join("\n");
  const more = total > invalidEntries.length ? `\n… and ${total - invalidEntries.length} more` : "";
  return `${message}\n\nUnsupported entries (${total}):\n${lines}${more}`;
}

function basename(path: string): string {
  const normalized = path.replace(/\\/g, "/");
  const idx = normalized.lastIndexOf("/");
  return idx >= 0 ? normalized.slice(idx + 1) : normalized;
}

function extensionOf(path: string): string {
  const base = basename(path);
  const dot = base.lastIndexOf(".");
  if (dot < 0 || dot === base.length - 1) {
    return "";
  }
  return base.slice(dot + 1).toLowerCase();
}

function hasDotDotSegment(path: string): boolean {
  return path.replace(/\\/g, "/").split("/").some((p) => p === "..");
}

function isIgnorableZipEntry(relativePath: string): boolean {
  const norm = relativePath.replace(/\\/g, "/");
  const lower = norm.toLowerCase();
  if (lower.startsWith("__macosx/")) {
    return true;
  }
  const base = basename(norm).toLowerCase();
  if (base === ".ds_store" || base === "thumbs.db" || base === "desktop.ini") {
    return true;
  }
  return false;
}

/**
 * Validates a batch ZIP before upload: readable archive, CRC where applicable,
 * no unsupported file types (except ignorable OS metadata), at least one invoice file,
 * and each invoice entry decompresses successfully.
 */
export async function validateBatchZip(file: File): Promise<BatchZipValidationResult> {
  if (!file.name.toLowerCase().endsWith(".zip")) {
    return { ok: false, message: "Please choose a .zip file." };
  }
  if (file.size === 0) {
    return { ok: false, message: "The ZIP file is empty." };
  }
  if (file.size > MAX_ZIP_BYTES) {
    return {
      ok: false,
      message: `ZIP is too large (${Math.round(file.size / (1024 * 1024))} MB). Maximum is ${MAX_ZIP_BYTES / (1024 * 1024)} MB.`
    };
  }

  let zip: JSZip;
  try {
    const buffer = await file.arrayBuffer();
    zip = await JSZip.loadAsync(buffer, { checkCRC32: true });
  } catch {
    return {
      ok: false,
      message:
        "This ZIP could not be read or failed integrity checks. It may be corrupted, truncated, or not a valid ZIP archive."
    };
  }

  const paths = Object.keys(zip.files).filter((p) => p.length > 0);
  if (paths.length === 0) {
    return { ok: false, message: "The ZIP archive contains no entries." };
  }

  const unsupported: string[] = [];
  const supportedPaths: string[] = [];

  for (const path of paths) {
    if (hasDotDotSegment(path)) {
      return { ok: false, message: "ZIP contains invalid paths (.. segments are not allowed)." };
    }
    const entry = zip.files[path];
    if (!entry || entry.dir) {
      continue;
    }
    if (isIgnorableZipEntry(path)) {
      continue;
    }
    const ext = extensionOf(path);
    if (!ext || !SUPPORTED_INVOICE_EXTENSIONS.has(ext)) {
      unsupported.push(path);
    } else {
      supportedPaths.push(path);
    }
  }

  if (unsupported.length > 0) {
    return {
      ok: false,
      message:
        "The ZIP contains unsupported files. Only PDF and images "
        + `(${[...SUPPORTED_INVOICE_EXTENSIONS].join(", ")}) are allowed. `
        + "Remove or replace the listed entries and try again.",
      invalidEntries: unsupported.slice(0, MAX_INVALID_SAMPLE),
      totalInvalid: unsupported.length
    };
  }

  if (supportedPaths.length === 0) {
    return {
      ok: false,
      message:
        "No supported invoice files were found in the ZIP. Add PDF or image files (JPG, PNG, WEBP, TIF, TIFF). OS files like __MACOSX are ignored."
    };
  }

  if (supportedPaths.length > MAX_INVOICE_FILES) {
    return {
      ok: false,
      message: `Too many invoice files in one batch (${supportedPaths.length}). Maximum is ${MAX_INVOICE_FILES}.`
    };
  }

  for (const path of supportedPaths) {
    const entry = zip.files[path];
    if (!entry) {
      return { ok: false, message: `Missing ZIP entry: ${path}` };
    }
    try {
      // Full inflate validates compressed streams; CRC is enforced on load when checkCRC32 is set.
      await entry.async("uint8array");
    } catch {
      return {
        ok: false,
        message: `ZIP entry is corrupted or failed CRC check: ${path}. Re-create the archive or remove damaged files.`
      };
    }
  }

  return { ok: true, supportedFileCount: supportedPaths.length };
}
