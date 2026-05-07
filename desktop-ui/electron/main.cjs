const { app, BrowserWindow, ipcMain, safeStorage } = require("electron");
const { spawn } = require("node:child_process");
const fs = require("node:fs");
const http = require("node:http");
const path = require("node:path");
const { createLicenseManager } = require("./license.cjs");

const isDev = !app.isPackaged;
const shouldOpenDevTools = process.env.COLLECTIFY_OPEN_DEVTOOLS === "1";
const backendBaseUrl = process.env.INVOICECHASER_API_BASE_URL || "http://127.0.0.1:8080";
const RUNTIME_START_TIMEOUT_MS = 30000;
const POLL_INTERVAL_MS = 800;
const licenseManager = createLicenseManager({ getUserDataPath: () => app.getPath("userData"), safeStorage });

let backendProcess = null;
let managedBackend = false;

function createWindow() {
  const win = new BrowserWindow({
    width: 1360,
    height: 900,
    minWidth: 1100,
    minHeight: 700,
    backgroundColor: "#07101d",
    icon: path.join(__dirname, "..", "build", "icon.png"),
    webPreferences: {
      preload: path.join(__dirname, "preload.cjs"),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true
    }
  });

  if (isDev) {
    win.loadURL("http://localhost:5173");
  } else {
    win.loadFile(path.join(__dirname, "..", "dist", "index.html"));
  }

  if (shouldOpenDevTools) {
    win.webContents.openDevTools({ mode: "detach" });
  }
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function probe(baseUrl, endpointPath) {
  return new Promise((resolve) => {
    const url = new URL(endpointPath, baseUrl);
    const req = http.get(url, (res) => {
      res.resume();
      resolve(Boolean(res.statusCode) && res.statusCode < 500);
    });
    req.setTimeout(1500, () => {
      req.destroy();
      resolve(false);
    });
    req.on("error", () => resolve(false));
  });
}

async function waitForReady(baseUrl, endpointPath, timeoutMs) {
  const start = Date.now();
  while (Date.now() - start < timeoutMs) {
    if (await probe(baseUrl, endpointPath)) {
      return true;
    }
    await sleep(POLL_INTERVAL_MS);
  }
  return false;
}

function findDevBackendJar() {
  const targetDir = path.join(__dirname, "..", "..", "target");
  if (!fs.existsSync(targetDir)) {
    return null;
  }
  const candidates = fs
    .readdirSync(targetDir)
    .filter((name) => name.endsWith(".jar") && !name.endsWith(".jar.original"))
    .map((name) => {
      const fullPath = path.join(targetDir, name);
      const stat = fs.statSync(fullPath);
      return { fullPath, mtimeMs: stat.mtimeMs, size: stat.size };
    })
    .sort((a, b) => (b.mtimeMs - a.mtimeMs) || (b.size - a.size));
  return candidates.length > 0 ? candidates[0].fullPath : null;
}

function resolveBackendJarPath() {
  if (app.isPackaged) {
    return path.join(process.resourcesPath, "backend", "invoicechaser.jar");
  }
  const prepared = path.join(__dirname, "..", "build", "backend", "invoicechaser.jar");
  if (fs.existsSync(prepared)) {
    return prepared;
  }
  return findDevBackendJar();
}

async function ensureBackendRunning() {
  if (await probe(backendBaseUrl, "/actuator/health")) {
    return;
  }
  if (await probe(backendBaseUrl, "/settings/notifications")) {
    return;
  }

  const jarPath = resolveBackendJarPath();
  if (!jarPath || !fs.existsSync(jarPath)) {
    console.warn("[invoicechaser] backend jar not found; skipping backend auto-start");
    return;
  }

  const userDataDir = app.getPath("userData");
  const storageDir = path.join(userDataDir, "invoice-storage");
  fs.mkdirSync(storageDir, { recursive: true });

  const backendUrl = new URL(backendBaseUrl);
  const backendPort = backendUrl.port || "8080";

  backendProcess = spawn("java", ["-jar", jarPath], {
    cwd: userDataDir,
    env: {
      ...process.env,
      INVOICE_STORAGE_PATH: storageDir,
      SPRING_DATASOURCE_URL: `jdbc:sqlite:${path.join(userDataDir, "invoicechaser.db")}`,
      SERVER_PORT: backendPort
    },
    stdio: "ignore",
    windowsHide: true
  });
  managedBackend = true;
  backendProcess.unref();

  const ready = await waitForReady(backendBaseUrl, "/settings/notifications", RUNTIME_START_TIMEOUT_MS);
  if (!ready) {
    console.warn("[invoicechaser] backend did not become ready within timeout");
  }
}

async function ensureRuntimeServices() {
  await ensureBackendRunning();
}

app.whenReady().then(async () => {
  ipcMain.handle("license:get-status", () => licenseManager.publicLicenseStatus());
  ipcMain.handle("license:start-trial", () => licenseManager.startTrial());
  ipcMain.handle("license:activate-file", (_event, licenseText) => licenseManager.activateWithLicenseFile(licenseText));

  await ensureRuntimeServices();
  createWindow();
  app.on("activate", () => {
    if (BrowserWindow.getAllWindows().length === 0) {
      createWindow();
    }
  });
});

app.on("before-quit", () => {
  if (managedBackend && backendProcess && !backendProcess.killed) {
    backendProcess.kill();
  }
});

app.on("window-all-closed", () => {
  if (process.platform !== "darwin") {
    app.quit();
  }
});
