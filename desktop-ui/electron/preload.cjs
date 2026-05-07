const { contextBridge, ipcRenderer } = require("electron");

contextBridge.exposeInMainWorld("desktopConfig", {
  apiBaseUrl: process.env.INVOICECHASER_API_BASE_URL || "http://127.0.0.1:8080"
});

contextBridge.exposeInMainWorld("desktopLicense", {
  getStatus: () => ipcRenderer.invoke("license:get-status"),
  startTrial: () => ipcRenderer.invoke("license:start-trial"),
  activateWithLicenseFile: (licenseText) => ipcRenderer.invoke("license:activate-file", licenseText)
});
