export {};

declare global {
  type DesktopLicenseStatus = {
    status: "NOT_STARTED" | "TRIAL_ACTIVE" | "TRIAL_EXPIRED" | "ACTIVE" | "LICENSE_EXPIRED" | "LICENSE_INVALID";
    allowed: boolean;
    trialStartedAt: string | null;
    trialExpiresAt: string | null;
    daysRemaining: number | null;
    licenseCustomer?: string | null;
    licenseEmail?: string | null;
    licensePlan?: string | null;
    licenseExpiresAt?: string | null;
  };

  interface Window {
    desktopConfig?: {
      apiBaseUrl?: string;
    };
    desktopLicense?: {
      getStatus: () => Promise<DesktopLicenseStatus>;
      startTrial: () => Promise<DesktopLicenseStatus>;
      activateWithLicenseFile: (licenseText: string) => Promise<{
        ok: boolean;
        status: DesktopLicenseStatus;
        message: string;
      }>;
    };
  }
}
