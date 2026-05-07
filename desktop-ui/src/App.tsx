import { useEffect, useMemo, useState } from "react";
import type { FormEvent } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  createCustomer,
  deleteInvoice,
  deleteCustomer,
  fetchCashflowForecast,
  fetchCustomers,
  fetchInboundResponses,
  fetchNotificationSettings,
  fetchBatches,
  fetchInvoices,
  markInvoiceResponse,
  previewMessage,
  sendInvoice,
  syncInboundResponses,
  replyToInboundResponse,
  updateInvoice,
  updateCustomer,
  uploadBatchZip,
  uploadInvoiceFile,
  uploadMappingFile,
  updateNotificationSettings
} from "./api";
import type {
  BatchItem,
  CashflowForecast,
  CustomerMappingItem,
  InboundEmailResponseItem,
  InvoiceItem,
  MessagePreview,
  NotificationSettings
} from "./api";
import { formatZipRejectionForAlert, validateBatchZip } from "./batchZipValidation";
import "./App.css";

const PAGE_SIZE = 20;
const THEME_STORAGE_KEY = "collectify.theme";
const SIGNUP_STORAGE_KEY = "collectify.signupComplete";
const SUPPORT_EMAIL = "appcollectify@gmail.com";
const SUPPORT_MAILTO = `mailto:${SUPPORT_EMAIL}`;
type DashboardTab = "dashboard" | "invoices" | "batches" | "settings" | "customers" | "responses" | "help";
type EmailTone = "PROFESSIONAL" | "FRIENDLY" | "FIRM";
type CashflowDateRange = "NEXT_30_DAYS" | "THIS_MONTH" | "THIS_QUARTER" | "THIS_YEAR" | "ALL";
type InvoiceSortOption = "created_desc" | "due_asc" | "due_desc" | "paid_asc" | "paid_desc";
type ResponseStatusFilter = "" | "NEW" | "REPLIED";
type ResponseTypeFilter = "" | "PROMISE_TO_PAY" | "QUERY" | "EXCUSE" | "DISPUTE" | "INFO" | "OTHER";
type SyncNotice = { type: "success" | "error"; message: string } | null;
type BusinessInvoiceStatus =
  | "EXTRACTING"
  | "READY"
  | "REMINDER_ACTIVE"
  | "OVERDUE"
  | "PAID"
  | "STOPPED"
  | "MANUAL_REVIEW"
  | "NEEDS_ATTENTION";

function App() {
  const [licenseStatus, setLicenseStatus] = useState<DesktopLicenseStatus | null>(null);
  const [licenseLoading, setLicenseLoading] = useState(true);
  const [signupComplete, setSignupComplete] = useState(() => localStorage.getItem(SIGNUP_STORAGE_KEY) === "true");

  useEffect(() => {
    let cancelled = false;
    async function loadStatus() {
      try {
        const status = window.desktopLicense
          ? await window.desktopLicense.getStatus()
          : {
              status: "ACTIVE" as const,
              allowed: true,
              trialStartedAt: null,
              trialExpiresAt: null,
              daysRemaining: null
            };
        if (!cancelled) {
          setLicenseStatus(status);
        }
      } finally {
        if (!cancelled) {
          setLicenseLoading(false);
        }
      }
    }
    loadStatus();
    return () => {
      cancelled = true;
    };
  }, []);

  if (licenseLoading || !licenseStatus) {
    return (
      <main className="app-shell">
        <section className="panel license-panel">
          <h2>Loading Collectify...</h2>
          <p className="panel-subtitle">Checking local trial status.</p>
        </section>
      </main>
    );
  }

  if (!licenseStatus.allowed && !signupComplete) {
    return (
      <SignupGate
        onSignupComplete={() => {
          localStorage.setItem(SIGNUP_STORAGE_KEY, "true");
          setSignupComplete(true);
        }}
      />
    );
  }

  if (!licenseStatus.allowed) {
    return <LicenseGate status={licenseStatus} onStatusChange={setLicenseStatus} />;
  }

  return <DashboardApp licenseStatus={licenseStatus} onLicenseStatusChange={setLicenseStatus} />;
}

function DashboardApp({
  licenseStatus,
  onLicenseStatusChange
}: {
  licenseStatus: DesktopLicenseStatus;
  onLicenseStatusChange: (status: DesktopLicenseStatus) => void;
}) {
  const queryClient = useQueryClient();
  const [page, setPage] = useState(0);
  const [responsePage, setResponsePage] = useState(0);
  const [statusFilter, setStatusFilter] = useState("");
  const [customerFilter, setCustomerFilter] = useState("");
  const [invoiceSort, setInvoiceSort] = useState<InvoiceSortOption>("created_desc");
  const [responseCustomerFilter, setResponseCustomerFilter] = useState("");
  const [responseStatusFilter, setResponseStatusFilter] = useState<ResponseStatusFilter>("");
  const [responseTypeFilter, setResponseTypeFilter] = useState<ResponseTypeFilter>("");
  const [responseFromDate, setResponseFromDate] = useState(() => getLastSevenDaysDateWindow().fromDate);
  const [responseToDate, setResponseToDate] = useState(() => getLastSevenDaysDateWindow().toDate);
  const [selectedInvoiceIds, setSelectedInvoiceIds] = useState<number[]>([]);
  const [managedInvoice, setManagedInvoice] = useState<InvoiceItem | null>(null);
  const [messagePreview, setMessagePreview] = useState<MessagePreview | null>(null);
  const [replyingToResponse, setReplyingToResponse] = useState<InboundEmailResponseItem | null>(null);
  const [replyBody, setReplyBody] = useState("");
  const [theme, setTheme] = useState(() => localStorage.getItem(THEME_STORAGE_KEY) || "black");
  const [activeTab, setActiveTab] = useState<DashboardTab>("dashboard");
  const [cashflowPeriod, setCashflowPeriod] = useState<"DAY" | "WEEK" | "MONTH">("MONTH");
  const [cashflowDateRange, setCashflowDateRange] = useState<CashflowDateRange>("THIS_MONTH");
  const [responsesAutoSyncDone, setResponsesAutoSyncDone] = useState(false);
  const [syncNotice, setSyncNotice] = useState<SyncNotice>(null);
  const cashflowDateWindow = useMemo(() => getCashflowDateWindow(cashflowDateRange), [cashflowDateRange]);
  const responseDateRangeValid = isResponseDateRangeValid(responseFromDate, responseToDate);
  const invoiceSortParams = useMemo(() => getInvoiceSortParams(invoiceSort), [invoiceSort]);

  const invoicesQuery = useQuery({
    queryKey: ["invoices", page, statusFilter, customerFilter, invoiceSort],
    queryFn: () =>
      fetchInvoices({
        page,
        size: PAGE_SIZE,
        sortBy: invoiceSortParams.sortBy,
        sortDir: invoiceSortParams.sortDir,
        status: statusFilter || undefined,
        customer: customerFilter || undefined
      }),
    refetchInterval: 5000
  });
  const invoiceRows = useMemo(
    () => (invoicesQuery.data?.items ?? []).filter((row) => !isProcessingInvoice(row)),
    [invoicesQuery.data?.items]
  );

  const cashflowQuery = useQuery({
    queryKey: ["cashflow", cashflowPeriod, cashflowDateRange, cashflowDateWindow.fromDate, cashflowDateWindow.toDate],
    queryFn: () => fetchCashflowForecast(cashflowPeriod, cashflowDateWindow.fromDate, cashflowDateWindow.toDate)
  });

  const batchesQuery = useQuery({
    queryKey: ["batches"],
    queryFn: () =>
      fetchBatches({
        page: 0,
        size: 10,
        sortBy: "id",
        sortDir: "desc"
      }),
    refetchInterval: 5000
  });

  const settingsQuery = useQuery({
    queryKey: ["notification-settings"],
    queryFn: fetchNotificationSettings
  });

  const customersQuery = useQuery({
    queryKey: ["customers"],
    queryFn: () =>
      fetchCustomers({
        page: 0,
        size: 200,
        sortBy: "updatedAt",
        sortDir: "desc"
      })
  });

  const responsesQuery = useQuery({
    queryKey: [
      "responses",
      responsePage,
      responseCustomerFilter,
      responseStatusFilter,
      responseTypeFilter,
      responseFromDate,
      responseToDate
    ],
    queryFn: () =>
      fetchInboundResponses({
        page: responsePage,
        size: PAGE_SIZE,
        customer: responseCustomerFilter.trim() || undefined,
        status: responseStatusFilter || undefined,
        responseType: responseTypeFilter || undefined,
        fromDate: responseFromDate || undefined,
        toDate: responseToDate || undefined
      }),
    enabled: responseDateRangeValid
  });

  const uploadMappingMutation = useMutation({
    mutationFn: (file: File) => uploadMappingFile(file),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["customers"] });
      window.alert("Customer mapping uploaded.");
    },
    onError: showError
  });

  const createCustomerMutation = useMutation({
    mutationFn: createCustomer,
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["customers"] });
      window.alert("Customer added.");
    },
    onError: showError
  });

  const updateCustomerMutation = useMutation({
    mutationFn: ({ id, payload }: { id: number; payload: Parameters<typeof updateCustomer>[1] }) =>
      updateCustomer(id, payload),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["customers"] });
      window.alert("Customer updated.");
    },
    onError: showError
  });

  const deleteCustomerMutation = useMutation({
    mutationFn: (id: number) => deleteCustomer(id),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["customers"] });
      window.alert("Customer deleted.");
    },
    onError: showError
  });

  const syncResponsesMutation = useMutation({
    mutationFn: async ({ silent = false }: { silent?: boolean } = {}) => {
      assertResponseDateRange(responseFromDate, responseToDate);
      const data = await syncInboundResponses({
        fromDate: responseFromDate || undefined,
        toDate: responseToDate || undefined
      });
      return { ...data, silent };
    },
    onSuccess: (data) => {
      queryClient.invalidateQueries({ queryKey: ["responses"] });
      queryClient.invalidateQueries({ queryKey: ["invoices"] });
      queryClient.invalidateQueries({ queryKey: ["cashflow"] });
      if (!data.silent) {
        setSyncNotice({ type: "success", message: formatInboxSyncSuccess(data) });
      }
    },
    onError: (error, variables) => {
      if (variables?.silent) {
        return;
      }
      setSyncNotice({ type: "error", message: formatInboxSyncError(error) });
    }
  });

  const replyToResponseMutation = useMutation({
    mutationFn: ({ id, body }: { id: number; body: string }) => replyToInboundResponse(id, body),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["responses"] });
      setReplyingToResponse(null);
      setReplyBody("");
      window.alert("Reply sent.");
    },
    onError: showError
  });

  const uploadInvoiceMutation = useMutation({
    mutationFn: (file: File) => uploadInvoiceFile(file),
    onSuccess: () => refreshAll(queryClient),
    onError: showError
  });

  const uploadBatchMutation = useMutation({
    mutationFn: ({ zip, mapping }: { zip: File; mapping?: File }) => uploadBatchZip(zip, mapping),
    onSuccess: () => refreshAll(queryClient),
    onError: (error) => showBatchZipUploadError(error)
  });

  const bulkStopRemindersMutation = useMutation({
    mutationFn: async (rows: InvoiceItem[]) => {
      let stopped = 0;
      let skipped = 0;
      for (const row of rows) {
        if (row.status === "PAID" || Boolean(row.responseReceivedAt)) {
          skipped++;
          continue;
        }
        await markInvoiceResponse(row.id);
        stopped++;
      }
      return { stopped, skipped };
    },
    onSuccess: (data) => {
      refreshAll(queryClient);
      window.alert(`Stopped reminders for ${data.stopped} invoice(s). Skipped: ${data.skipped}.`);
    },
    onError: showError
  });

  const bulkSendInvoicesMutation = useMutation({
    mutationFn: async (rows: InvoiceItem[]) => {
      let sent = 0;
      let skipped = 0;
      for (const row of rows) {
        if (!row.customerEmail) {
          skipped++;
          continue;
        }
        await sendInvoice(row.id);
        sent++;
      }
      return { sent, skipped };
    },
    onSuccess: (data) => {
      refreshAll(queryClient);
      const skippedMessage = data.skipped > 0
        ? `\n\n${data.skipped} invoice(s) were skipped because the customer email is missing. Add the email in Customer Directory, then send again.`
        : "";
      window.alert(`Reminder emails sent successfully for ${data.sent} invoice(s).${skippedMessage}`);
    },
    onError: showError
  });

  const updateInvoiceMutation = useMutation({
    mutationFn: ({ id, payload }: { id: number; payload: Parameters<typeof updateInvoice>[1] }) =>
      updateInvoice(id, payload),
    onSuccess: () => {
      refreshAll(queryClient);
      window.alert("Invoice updated.");
    },
    onError: showError
  });

  const deleteInvoiceMutation = useMutation({
    mutationFn: (id: number) => deleteInvoice(id),
    onSuccess: () => {
      refreshAll(queryClient);
      setManagedInvoice(null);
      window.alert("Invoice deleted.");
    },
    onError: showError
  });

  const previewMessageMutation = useMutation({
    mutationFn: (invoiceId: number) => previewMessage(invoiceId, "INVOICE"),
    onSuccess: (data) => setMessagePreview(data),
    onError: showError
  });

  const saveSettingsMutation = useMutation({
    mutationFn: updateNotificationSettings,
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["notification-settings"] });
      window.alert("Saved.");
    },
    onError: showError
  });

  useEffect(() => {
    document.body.setAttribute("data-theme", theme);
    localStorage.setItem(THEME_STORAGE_KEY, theme);
  }, [theme]);

  useEffect(() => {
    const ids = invoiceRows.map((row) => row.id);
    setSelectedInvoiceIds(ids);
  }, [invoiceRows]);

  useEffect(() => {
    if (activeTab === "responses" && !responsesAutoSyncDone && !syncResponsesMutation.isPending) {
      setResponsesAutoSyncDone(true);
      syncResponsesMutation.mutate({ silent: true });
    }
  }, [activeTab, responsesAutoSyncDone, syncResponsesMutation]);

  const metrics = useMemo(() => {
    const statusList = invoiceRows.map(deriveBusinessStatus);
    return {
      total: invoiceRows.length,
      ready: statusList.filter((status) => status === "READY").length,
      active: statusList.filter((status) => status === "REMINDER_ACTIVE").length,
      overdue: statusList.filter((status) => status === "OVERDUE").length,
      paid: statusList.filter((status) => status === "PAID").length,
      issue: statusList.filter((status) => status === "NEEDS_ATTENTION" || status === "MANUAL_REVIEW").length
    };
  }, [invoiceRows]);

  const loadError = invoicesQuery.isError
    ? extractMessage(invoicesQuery.error)
    : batchesQuery.isError
      ? extractMessage(batchesQuery.error)
      : settingsQuery.isError
        ? extractMessage(settingsQuery.error)
      : customersQuery.isError
        ? extractMessage(customersQuery.error)
      : responsesQuery.isError
        ? extractMessage(responsesQuery.error)
      : cashflowQuery.isError
        ? extractMessage(cashflowQuery.error)
      : null;

  return (
    <main className="app-shell">
      <header className="header">
        <div className="brand-lockup">
          <img src="/collectify-icon.png" alt="" />
          <div>
            <h1>Collectify</h1>
            <p>Professional invoice collections, reminders, and cashflow visibility.</p>
          </div>
        </div>
        <div className="header-controls">
          <span className="license-pill">
            {licenseStatus.status === "ACTIVE"
              ? "Activated"
              : `Trial: ${licenseStatus.daysRemaining ?? 0} days left`}
          </span>
          <label>
            Screen Theme
            <select value={theme} onChange={(e) => setTheme(e.target.value)}>
              <option value="black">Black</option>
              <option value="white">White</option>
            </select>
          </label>
        </div>
      </header>

      <section className="cards">
        <MetricCard label="Total Invoices" value={metrics.total} />
        <MetricCard label="Ready To Send" value={metrics.ready} />
        <MetricCard label="Reminder Active" value={metrics.active} />
        <MetricCard label="Due Date Passed" value={metrics.overdue} />
        <MetricCard label="Paid" value={metrics.paid} />
        <MetricCard label="Needs Attention" value={metrics.issue} accent="danger" />
      </section>
      <p className="metrics-note">
        Status cards except Total are calculated from the currently loaded invoice rows.
      </p>

      {loadError && (
        <section className="panel error-banner">
          <strong>Unable to load data from backend.</strong>
          <p>{loadError}</p>
          <p>Check backend URL shown in header and ensure backend is running.</p>
        </section>
      )}

      <section className="panel">
        <h2>Operations</h2>
        <div className="ops-grid">
          <SingleUploadForm
            loading={uploadInvoiceMutation.isPending}
            onSubmit={(file) => uploadInvoiceMutation.mutate(file)}
          />
          <BatchUploadForm
            loading={uploadBatchMutation.isPending}
            onSubmit={async (zip) => {
              const validation = await validateBatchZip(zip);
              if (!validation.ok) {
                window.alert(
                  formatZipRejectionForAlert(validation.message, validation.invalidEntries, validation.totalInvalid)
                );
                return;
              }
              uploadBatchMutation.mutate({ zip });
            }}
          />
        </div>
      </section>

      <section className="tab-nav">
        <button
          className={`tab-btn${activeTab === "dashboard" ? " active" : ""}`}
          onClick={() => setActiveTab("dashboard")}
        >
          Cashflow Dashboard
        </button>
        <button
          className={`tab-btn${activeTab === "invoices" ? " active" : ""}`}
          onClick={() => setActiveTab("invoices")}
        >
          Invoice List
        </button>
        <button
          className={`tab-btn${activeTab === "batches" ? " active" : ""}`}
          onClick={() => setActiveTab("batches")}
        >
          Batch Monitor
        </button>
        <button
          className={`tab-btn${activeTab === "settings" ? " active" : ""}`}
          onClick={() => setActiveTab("settings")}
        >
          Automation Settings
        </button>
        <button
          className={`tab-btn${activeTab === "customers" ? " active" : ""}`}
          onClick={() => setActiveTab("customers")}
        >
          Customer Directory
        </button>
        <button
          className={`tab-btn${activeTab === "responses" ? " active" : ""}`}
          onClick={() => setActiveTab("responses")}
        >
          Customer Responses
        </button>
        <button
          className={`tab-btn${activeTab === "help" ? " active" : ""}`}
          onClick={() => setActiveTab("help")}
        >
          Help / About
        </button>
      </section>

      {activeTab === "dashboard" && (
        <section className="panel">
          <h2>Cashflow Dashboard</h2>
          <p className="panel-subtitle">
            Compare collected invoices with expected collections for the selected date window.
          </p>
          <div className="filters">
            <label>
              Date window
              <select value={cashflowDateRange} onChange={(e) => setCashflowDateRange(e.target.value as CashflowDateRange)}>
                <option value="NEXT_30_DAYS">Next 30 days</option>
                <option value="THIS_MONTH">This month</option>
                <option value="THIS_QUARTER">This quarter</option>
                <option value="THIS_YEAR">This year</option>
                <option value="ALL">All dates</option>
              </select>
            </label>
            <label>
              Group by
              <select value={cashflowPeriod} onChange={(e) => setCashflowPeriod(e.target.value as "DAY" | "WEEK" | "MONTH")}>
                <option value="DAY">Day</option>
                <option value="WEEK">Week</option>
                <option value="MONTH">Month</option>
              </select>
            </label>
          </div>
          {cashflowQuery.data ? <CashflowDashboard data={cashflowQuery.data} /> : <p className="muted">Loading forecast...</p>}
        </section>
      )}

      {activeTab === "invoices" && (
        <section className="panel panel-invoices">
          <h2>Invoice List</h2>
          <p className="panel-subtitle">Track reminders, overdue invoices, payment, and customer responses.</p>
          <div className="filters">
            <label>
              Status
              <select value={statusFilter} onChange={(e) => { setPage(0); setStatusFilter(e.target.value); }}>
                <option value="">All</option>
                <option value="READY">Ready</option>
                <option value="REMINDER_ACTIVE">Reminder Active</option>
                <option value="PAID">PAID</option>
                <option value="OVERDUE">OVERDUE</option>
                <option value="NEEDS_ATTENTION">Needs Attention</option>
              </select>
            </label>
            <label>
              Customer
              <input value={customerFilter} onChange={(e) => { setPage(0); setCustomerFilter(e.target.value); }} placeholder="Name or email" />
            </label>
            <label>
              Sort by
              <select
                value={invoiceSort}
                onChange={(e) => {
                  setPage(0);
                  setInvoiceSort(e.target.value as InvoiceSortOption);
                }}
              >
                <option value="created_desc">Newest uploaded</option>
                <option value="due_asc">Due date: earliest first</option>
                <option value="due_desc">Due date: latest first</option>
                <option value="paid_desc">Paid date: latest first</option>
                <option value="paid_asc">Paid date: earliest first</option>
              </select>
            </label>
            <button
              className="primary filter-action-button"
              onClick={() => {
                const rows = invoiceRows.filter((row) => selectedInvoiceIds.includes(row.id));
                if (rows.length === 0) {
                  window.alert("Select at least one invoice.");
                  return;
                }
                bulkSendInvoicesMutation.mutate(rows);
              }}
              disabled={bulkSendInvoicesMutation.isPending}
            >
              Send Reminder
            </button>
            <button
              className="primary filter-action-button"
              onClick={() => {
                const rows = invoiceRows.filter((row) => selectedInvoiceIds.includes(row.id));
                if (rows.length === 0) {
                  window.alert("Select at least one invoice.");
                  return;
                }
                bulkStopRemindersMutation.mutate(rows);
              }}
              disabled={bulkStopRemindersMutation.isPending}
            >
              Stop Reminder
            </button>
          </div>
          {(invoicesQuery.data?.items ?? []).some(isProcessingInvoice) && (
            <p className="muted">OCR is processing recent uploads. They will appear here after fields are available.</p>
          )}
          <InvoiceTable
            rows={invoiceRows}
            selectedIds={selectedInvoiceIds}
            onSelectedIdsChange={setSelectedInvoiceIds}
            onManage={(row) => setManagedInvoice(row)}
          />
          <Pagination
            page={invoicesQuery.data?.page ?? 0}
            totalPages={invoicesQuery.data?.totalPages ?? 0}
            onPrev={() => setPage((p) => Math.max(0, p - 1))}
            onNext={() => setPage((p) => p + 1)}
          />
        </section>
      )}

      {managedInvoice && (
        <InvoiceManageDialog
          invoice={managedInvoice}
          saving={updateInvoiceMutation.isPending}
          deleting={deleteInvoiceMutation.isPending}
          onClose={() => setManagedInvoice(null)}
          onSave={(payload) => {
            updateInvoiceMutation.mutate({
              id: managedInvoice.id,
              payload
            });
            setManagedInvoice(null);
          }}
          onPreview={() => previewMessageMutation.mutate(managedInvoice.id)}
          previewing={previewMessageMutation.isPending}
          onDelete={() => {
            const confirmed = window.confirm(`Delete invoice #${managedInvoice.id}?`);
            if (!confirmed) {
              return;
            }
            deleteInvoiceMutation.mutate(managedInvoice.id);
          }}
        />
      )}

      {messagePreview && (
        <MessagePreviewDialog preview={messagePreview} onClose={() => setMessagePreview(null)} />
      )}

      {activeTab === "batches" && (
        <section className="panel panel-batches">
          <h2>Batch Monitor</h2>
          <p className="panel-subtitle">Track upload progress and outcomes for ZIP batches.</p>
          <BatchTable rows={batchesQuery.data?.items ?? []} />
        </section>
      )}

      {activeTab === "settings" && (
        <section className="panel">
          <h2>Automation Settings</h2>
          <p className="panel-subtitle">
            Configure sender identity, reminder behavior, customer mapping upload, and invoice extraction hints.
          </p>
          <UploadMappingForm
            loading={uploadMappingMutation.isPending}
            onSubmit={(file) => uploadMappingMutation.mutate(file)}
          />
          {settingsQuery.data ? (
            <NotificationSettingsForm
              initial={settingsQuery.data}
              loading={saveSettingsMutation.isPending}
              onSave={(payload) => saveSettingsMutation.mutate(payload)}
            />
          ) : settingsQuery.isLoading ? (
            <p className="muted">Loading settings...</p>
          ) : (
            <p className="muted">Unable to load settings.</p>
          )}
        </section>
      )}

      {activeTab === "customers" && (
        <section className="panel">
          <h2>Customer Directory</h2>
          <p className="panel-subtitle">
            Manage customer ID, name, and email mappings used for invoice delivery.
          </p>
          <CustomerDirectory
            rows={customersQuery.data?.items ?? []}
            loading={customersQuery.isLoading}
            saveInProgress={createCustomerMutation.isPending || updateCustomerMutation.isPending}
            deleteInProgress={deleteCustomerMutation.isPending}
            onCreate={(payload) => createCustomerMutation.mutate(payload)}
            onUpdate={(id, payload) => updateCustomerMutation.mutate({ id, payload })}
            onDelete={(id) => deleteCustomerMutation.mutate(id)}
          />
        </section>
      )}

      {activeTab === "responses" && (
        <section className="panel">
          <h2>Customer Responses</h2>
          <p className="panel-subtitle">
            Sync and manage replies only from email addresses listed in Customer Directory.
          </p>
          <div className="filters response-filters">
            <label>
              Customer / email
              <input
                value={responseCustomerFilter}
                onChange={(e) => {
                  setResponsePage(0);
                  setResponseCustomerFilter(e.target.value);
                }}
                placeholder="Name or email"
              />
            </label>
            <label>
              Status
              <select
                value={responseStatusFilter}
                onChange={(e) => {
                  setResponsePage(0);
                  setResponseStatusFilter(e.target.value as ResponseStatusFilter);
                }}
              >
                <option value="">All</option>
                <option value="NEW">New</option>
                <option value="REPLIED">Replied</option>
              </select>
            </label>
            <label>
              Type
              <select
                value={responseTypeFilter}
                onChange={(e) => {
                  setResponsePage(0);
                  setResponseTypeFilter(e.target.value as ResponseTypeFilter);
                }}
              >
                <option value="">All</option>
                <option value="PROMISE_TO_PAY">Promise to Pay</option>
                <option value="QUERY">Query</option>
                <option value="EXCUSE">Excuse</option>
                <option value="DISPUTE">Dispute</option>
                <option value="INFO">Info</option>
                <option value="OTHER">Other</option>
              </select>
            </label>
            <label>
              From
              <input
                type="date"
                value={responseFromDate}
                onChange={(e) => {
                  setResponsePage(0);
                  setResponseFromDate(e.target.value);
                }}
              />
            </label>
            <label>
              To
              <input
                type="date"
                value={responseToDate}
                onChange={(e) => {
                  setResponsePage(0);
                  setResponseToDate(e.target.value);
                }}
              />
            </label>
            <button
              className="primary filter-action-button"
              onClick={() => {
                setSyncNotice(null);
                syncResponsesMutation.mutate({ silent: false });
              }}
              disabled={syncResponsesMutation.isPending}
            >
              {syncResponsesMutation.isPending ? "Syncing..." : "Sync Inbox"}
            </button>
            <button
              onClick={() => {
                const lastSevenDays = getLastSevenDaysDateWindow();
                setResponsePage(0);
                setResponseCustomerFilter("");
                setResponseStatusFilter("");
                setResponseTypeFilter("");
                setResponseFromDate(lastSevenDays.fromDate);
                setResponseToDate(lastSevenDays.toDate);
              }}
            >
              Reset
            </button>
          </div>
          <p className="field-hint">
            Best practice: keep response sync to a 31-day window. Statuses are New and Replied.
          </p>
          {!responseDateRangeValid && (
            <p className="field-hint validation-error">Choose a valid response date range up to 31 days.</p>
          )}
          {syncNotice && (
            <div className={`sync-notice sync-notice-${syncNotice.type}`} role="status">
              {syncNotice.message}
            </div>
          )}
          <ResponsesTable
            rows={responsesQuery.data?.items ?? []}
            loading={responsesQuery.isLoading}
            replying={replyToResponseMutation.isPending}
            onReply={(row) => {
              const template = row.invoiceId
                ? `Hello,\n\nThanks for your response regarding invoice #${row.invoiceId}. We will review and get back shortly.\n\nRegards`
                : "Hello,\n\nThanks for your response. We will review and get back shortly.\n\nRegards";
              setReplyingToResponse(row);
              setReplyBody(template);
            }}
          />
          <Pagination
            page={responsesQuery.data?.page ?? 0}
            totalPages={responsesQuery.data?.totalPages ?? 0}
            onPrev={() => setResponsePage((p) => Math.max(0, p - 1))}
            onNext={() => setResponsePage((p) => p + 1)}
          />
        </section>
      )}

      {replyingToResponse && (
        <ReplyToCustomerDialog
          response={replyingToResponse}
          body={replyBody}
          sending={replyToResponseMutation.isPending}
          onBodyChange={setReplyBody}
          onClose={() => {
            if (replyToResponseMutation.isPending) {
              return;
            }
            setReplyingToResponse(null);
            setReplyBody("");
          }}
          onSend={() => {
            if (!replyBody.trim()) {
              window.alert("Reply message cannot be empty.");
              return;
            }
            replyToResponseMutation.mutate({ id: replyingToResponse.id, body: replyBody.trim() });
          }}
        />
      )}

      {activeTab === "help" && (
        <HelpAboutPanel licenseStatus={licenseStatus} onLicenseStatusChange={onLicenseStatusChange} />
      )}
    </main>
  );
}

function MetricCard({
  label,
  value,
  accent
}: {
  label: string;
  value: number;
  accent?: "danger";
}) {
  return (
    <article className={`card${accent ? ` card-${accent}` : ""}`}>
      <span>{label}</span>
      <strong>{value}</strong>
    </article>
  );
}

function HelpAboutPanel({
  licenseStatus,
  onLicenseStatusChange
}: {
  licenseStatus: DesktopLicenseStatus;
  onLicenseStatusChange: (status: DesktopLicenseStatus) => void;
}) {
  const year = new Date().getFullYear();

  return (
    <section className="panel help-panel">
      <h2>Help / About</h2>
      <p className="panel-subtitle">
        Customer manual, support details, and application information for Collectify operators.
      </p>

      <div className="help-grid">
        <article className="help-card">
          <h3>User Manual</h3>
          <ol>
            <li>Upload customer mappings first, using CSV or XLSX columns for customer ID and primary email.</li>
            <li>Upload one invoice, or a ZIP batch of invoice PDFs/images, from Operations.</li>
            <li>Review extracted invoice fields in Invoice List before sending customer emails.</li>
            <li>Use Preview Email to confirm the outgoing invoice message.</li>
            <li>Send invoices, sync Customer Responses, and reply to customer messages after review.</li>
            <li>Use Cashflow Dashboard to compare collected, will-be-collected, and not-collected invoices.</li>
          </ol>
        </article>

        <article className="help-card">
          <h3>Operational Best Practices</h3>
          <ul>
            <li>Keep Customer Directory email addresses accurate before syncing inbound responses.</li>
            <li>Use a 31-day inbox sync window for reliable performance and focused review.</li>
            <li>Check Needs Attention rows before bulk sending reminders.</li>
            <li>Configure sender identity, reminder timing, and payment link base URL in Automation Settings.</li>
          </ul>
        </article>

        <article className="help-card help-card-wide">
          <h3>Invoice Status Guide</h3>
          <p>Use these statuses to decide which invoices need review, sending, follow-up, or no action.</p>
          <InvoiceStatusGuide />
        </article>

        <article className="help-card">
          <h3>Contact Information</h3>
          <p>
            For support, contact your Collectify administrator or the finance operations owner responsible for this
            installation.
          </p>
          <p>
            Support email: <a href={SUPPORT_MAILTO}>{SUPPORT_EMAIL}</a>
          </p>
        </article>

        <article className="help-card">
          <h3>About</h3>
          <p>
            Collectify helps teams upload invoices, manage customer reminders, review inbound replies, and forecast
            collection status from payment activity and customer responses.
          </p>
          <p className="copyright">Copyright (c) {year} Collectify. All rights reserved.</p>
        </article>

        <article className="help-card help-card-wide">
          <LicenseActivationCard status={licenseStatus} onStatusChange={onLicenseStatusChange} compact />
        </article>
      </div>
    </section>
  );
}

function SignupGate({ onSignupComplete }: { onSignupComplete: () => void }) {
  return (
    <main className="app-shell license-shell">
      <section className="panel license-panel signup-gate-panel">
        <div className="license-brand">
          <img src="/collectify-icon.png" alt="" />
          <h1>Collectify</h1>
        </div>
        <SignupPanel
          onSubmitted={onSignupComplete}
          subtitle="Sign up with Collectify support first. After sending your details, you can start the trial or upload a license file."
        />
      </section>
    </main>
  );
}

function SignupPanel({
  onSubmitted,
  subtitle = "Send your details to Collectify support and the team will follow up with activation or onboarding help."
}: {
  onSubmitted?: () => void;
  subtitle?: string;
}) {
  const [form, setForm] = useState({
    name: "",
    company: "",
    email: "",
    phone: "",
    teamSize: "",
    message: ""
  });
  const [submitted, setSubmitted] = useState(false);

  function updateField(field: keyof typeof form, value: string) {
    setForm((current) => ({ ...current, [field]: value }));
    setSubmitted(false);
  }

  function submitSignup(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const subject = "Collectify signup request";
    const body = [
      "Collectify signup request",
      "",
      `Name: ${form.name}`,
      `Company: ${form.company}`,
      `Email: ${form.email}`,
      `Phone: ${form.phone || "Not provided"}`,
      `Team size: ${form.teamSize || "Not provided"}`,
      "",
      "Message:",
      form.message || "Not provided"
    ].join("\n");

    window.location.href = `${SUPPORT_MAILTO}?subject=${encodeURIComponent(subject)}&body=${encodeURIComponent(body)}`;
    setSubmitted(true);
    onSubmitted?.();
  }

  return (
    <section className="signup-panel">
      <h2>Sign Up For Collectify</h2>
      <p className="panel-subtitle">
        {subtitle}
      </p>

      <form className="signup-form" onSubmit={submitSignup}>
        <label>
          Full name
          <input
            value={form.name}
            onChange={(event) => updateField("name", event.target.value)}
            placeholder="Your name"
            required
          />
        </label>
        <label>
          Company
          <input
            value={form.company}
            onChange={(event) => updateField("company", event.target.value)}
            placeholder="Company name"
            required
          />
        </label>
        <label>
          Email
          <input
            type="email"
            value={form.email}
            onChange={(event) => updateField("email", event.target.value)}
            placeholder="you@company.com"
            required
          />
        </label>
        <label>
          Phone
          <input
            value={form.phone}
            onChange={(event) => updateField("phone", event.target.value)}
            placeholder="+1 555 0100"
          />
        </label>
        <label>
          Team size
          <select value={form.teamSize} onChange={(event) => updateField("teamSize", event.target.value)}>
            <option value="">Select team size</option>
            <option value="1-5">1-5 users</option>
            <option value="6-20">6-20 users</option>
            <option value="21-50">21-50 users</option>
            <option value="51+">51+ users</option>
          </select>
        </label>
        <label className="signup-form-wide">
          Notes
          <textarea
            value={form.message}
            onChange={(event) => updateField("message", event.target.value)}
            placeholder="Tell us what you need help with."
          />
        </label>
        <div className="signup-actions signup-form-wide">
          <button className="primary" type="submit">
            Send Details To Support
          </button>
          <span className="field-hint">
            This opens your email app addressed to {SUPPORT_EMAIL}.
          </span>
        </div>
      </form>
      {submitted && (
        <p className="muted">
          Your email app should now show the signup request. Send that email so Collectify support receives the details.
        </p>
      )}
    </section>
  );
}

function InvoiceStatusGuide() {
  return (
    <div className="status-legend help-status-guide">
      <span className="status-badge status-processed">READY</span>
      <span className="status-legend-text">Ready to send first email</span>
      <span className="status-badge status-error">MANUAL REVIEW</span>
      <span className="status-legend-text">OCR needs human verification before sending</span>
      <span className="status-badge status-processed">REMINDER ACTIVE</span>
      <span className="status-legend-text">Email/reminders in progress</span>
      <span className="status-badge status-paid">PAID</span>
      <span className="status-legend-text">Payment received</span>
      <span className="status-badge status-stopped">STOPPED</span>
      <span className="status-legend-text">Customer responded; reminders stopped</span>
      <span className="status-badge status-overdue">OVERDUE</span>
      <span className="status-legend-text">Past due and not settled</span>
      <span className="status-badge status-error">ERROR</span>
      <span className="status-legend-text">Needs attention</span>
    </div>
  );
}

function UploadMappingForm({ onSubmit, loading }: { onSubmit: (file: File) => void; loading: boolean }) {
  return (
    <form className="upload-form" onSubmit={(e) => {
      e.preventDefault();
      const fileInput = e.currentTarget.elements.namedItem("mappingFile") as HTMLInputElement;
      const file = fileInput.files?.[0];
      if (!file) return;
      onSubmit(file);
      e.currentTarget.reset();
    }}>
      <h3>Upload Customer Mapping</h3>
      <small>Accepted: CSV or XLSX with customer_name and email columns.</small>
      <input type="file" name="mappingFile" accept=".xlsx,.csv" required />
      <button className="primary" disabled={loading}>Upload Mapping</button>
    </form>
  );
}

function SingleUploadForm({ onSubmit, loading }: { onSubmit: (file: File) => void; loading: boolean }) {
  return (
    <form className="upload-form" onSubmit={(e) => {
      e.preventDefault();
      const fileInput = e.currentTarget.elements.namedItem("invoiceFile") as HTMLInputElement;
      const file = fileInput.files?.[0];
      if (!file) return;
      onSubmit(file);
      e.currentTarget.reset();
    }}>
      <h3>Upload Single Invoice (PDF/Image)</h3>
      <small>Accepted: PDF, JPG, JPEG, PNG, WEBP, TIF, TIFF. Upload limit: 25 MB per file.</small>
      <input type="file" name="invoiceFile" accept=".pdf,.jpg,.jpeg,.png,.webp,.tif,.tiff" required />
      <button className="primary" disabled={loading}>Upload Invoice</button>
    </form>
  );
}

function BatchUploadForm({
  onSubmit,
  loading
}: {
  onSubmit: (zip: File) => void | Promise<void>;
  loading: boolean;
}) {
  return (
    <form className="upload-form" onSubmit={(e) => {
      e.preventDefault();
      const form = e.currentTarget;
      const zipInput = form.elements.namedItem("zipFile") as HTMLInputElement;
      const zip = zipInput.files?.[0];
      if (!zip) return;
      void Promise.resolve(onSubmit(zip)).finally(() => {
        form.reset();
      });
    }}>
      <h3>Upload Batch ZIP (PDF/Image files)</h3>
      <small>
        Upload a ZIP with only invoice PDFs/images. Invalid or corrupted files are blocked. Upload limit: 512 MB per ZIP.
      </small>
      <input type="file" name="zipFile" accept=".zip" required />
      <button className="primary" disabled={loading}>Upload Batch</button>
    </form>
  );
}

function CustomerDirectory({
  rows,
  loading,
  saveInProgress,
  deleteInProgress,
  onCreate,
  onUpdate,
  onDelete
}: {
  rows: CustomerMappingItem[];
  loading: boolean;
  saveInProgress: boolean;
  deleteInProgress: boolean;
  onCreate: (payload: { customerName?: string | null; email: string }) => void;
  onUpdate: (id: number, payload: { customerName?: string | null; email: string }) => void;
  onDelete: (id: number) => void;
}) {
  const [newCustomerName, setNewCustomerName] = useState("");
  const [newCustomerEmail, setNewCustomerEmail] = useState("");
  const [editingId, setEditingId] = useState<number | null>(null);
  const [editCustomerName, setEditCustomerName] = useState("");
  const [editCustomerEmail, setEditCustomerEmail] = useState("");

  const startEdit = (row: CustomerMappingItem) => {
    setEditingId(row.id);
    setEditCustomerName(row.customerName || "");
    setEditCustomerEmail(row.email);
  };

  const cancelEdit = () => {
    setEditingId(null);
    setEditCustomerName("");
    setEditCustomerEmail("");
  };

  const submitCreate = () => {
    if (!newCustomerEmail.trim() || !newCustomerName.trim()) {
      window.alert("Customer name and email are required.");
      return;
    }
    onCreate({
      customerName: newCustomerName.trim() || null,
      email: newCustomerEmail.trim()
    });
    setNewCustomerName("");
    setNewCustomerEmail("");
  };

  const submitUpdate = (id: number) => {
    if (!editCustomerEmail.trim() || !editCustomerName.trim()) {
      window.alert("Customer name and email are required.");
      return;
    }
    onUpdate(id, {
      customerName: editCustomerName.trim() || null,
      email: editCustomerEmail.trim()
    });
    cancelEdit();
  };

  return (
    <div className="customer-directory">
      <div className="customer-create-row">
        <input
          value={newCustomerName}
          onChange={(e) => setNewCustomerName(e.target.value)}
          placeholder="Customer name"
        />
        <input
          value={newCustomerEmail}
          onChange={(e) => setNewCustomerEmail(e.target.value)}
          placeholder="customer@company.com"
        />
        <button className="primary" onClick={submitCreate} disabled={saveInProgress}>
          Add Customer
        </button>
      </div>
      <div className="table-wrap">
        <table className="customer-table">
          <thead>
            <tr>
              <th>ID</th>
              <th>Name</th>
              <th>Email</th>
              <th>Updated</th>
              <th>Actions</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((row) => (
              <tr key={row.id}>
                <td>{row.id}</td>
                <td>
                  {editingId === row.id ? (
                    <input value={editCustomerName} onChange={(e) => setEditCustomerName(e.target.value)} />
                  ) : (
                    row.customerName || "-"
                  )}
                </td>
                <td>
                  {editingId === row.id ? (
                    <input value={editCustomerEmail} onChange={(e) => setEditCustomerEmail(e.target.value)} />
                  ) : (
                    row.email
                  )}
                </td>
                <td>{formatDateTime(row.updatedAt)}</td>
                <td className="actions">
                  {editingId === row.id ? (
                    <>
                      <button onClick={() => submitUpdate(row.id)} disabled={saveInProgress}>Save</button>
                      <button onClick={cancelEdit}>Cancel</button>
                    </>
                  ) : (
                    <>
                      <button onClick={() => startEdit(row)} disabled={saveInProgress}>Edit</button>
                      <button
                        onClick={() => {
                          if (window.confirm(`Delete customer ${row.customerName || row.email}?`)) {
                            onDelete(row.id);
                          }
                        }}
                        disabled={deleteInProgress}
                      >
                        Delete
                      </button>
                    </>
                  )}
                </td>
              </tr>
            ))}
            {!loading && rows.length === 0 && (
              <tr>
                <td colSpan={5} className="muted">No customers found.</td>
              </tr>
            )}
          </tbody>
        </table>
      </div>
    </div>
  );
}

function ResponsesTable({
  rows,
  loading,
  replying,
  onReply
}: {
  rows: InboundEmailResponseItem[];
  loading: boolean;
  replying: boolean;
  onReply: (row: InboundEmailResponseItem) => void;
}) {
  return (
    <div className="table-wrap">
      <table className="responses-table">
        <thead>
          <tr>
            <th>Received</th>
            <th>Customer</th>
            <th>Invoice</th>
            <th>From</th>
            <th>Type</th>
            <th>Subject</th>
            <th>Preview</th>
            <th>Status</th>
            <th>Actions</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <tr key={row.id}>
              <td>{formatDateTime(row.receivedAt)}</td>
              <td>{row.customerName || "-"}</td>
              <td>{row.invoiceId ?? "-"}</td>
              <td>{row.fromEmail}</td>
              <td>{formatResponseType(row.responseType)}</td>
              <td>{row.subject || "-"}</td>
              <td>{row.bodyPreview || "-"}</td>
              <td>
                <span className={`status-badge status-${row.status.toLowerCase()}`}>{formatResponseStatus(row.status)}</span>
              </td>
              <td className="actions">
                <button onClick={() => onReply(row)} disabled={replying}>Reply</button>
              </td>
            </tr>
          ))}
          {!loading && rows.length === 0 && (
            <tr>
              <td colSpan={9} className="muted">No customer responses found.</td>
            </tr>
          )}
        </tbody>
      </table>
    </div>
  );
}

function ReplyToCustomerDialog({
  response,
  body,
  sending,
  onBodyChange,
  onClose,
  onSend
}: {
  response: InboundEmailResponseItem;
  body: string;
  sending: boolean;
  onBodyChange: (body: string) => void;
  onClose: () => void;
  onSend: () => void;
}) {
  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    onSend();
  }

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <form className="modal-card reply-modal" onSubmit={handleSubmit} onClick={(e) => e.stopPropagation()}>
        <div className="modal-title-row">
          <div>
            <h3>Reply to Customer</h3>
            <p className="muted">
              To: {response.fromEmail}
              {response.customerName ? ` (${response.customerName})` : ""}
            </p>
          </div>
          <button type="button" onClick={onClose} disabled={sending}>Close</button>
        </div>
        <div className="preview-meta">
          <span><strong>Subject:</strong> {response.subject || "Regarding your invoice"}</span>
          <span><strong>Invoice:</strong> {response.invoiceId ?? "-"}</span>
          <span><strong>Customer:</strong> {response.customerName || "-"}</span>
        </div>
        <label className="reply-body-field">
          Message
          <textarea
            value={body}
            onChange={(event) => onBodyChange(event.target.value)}
            disabled={sending}
            autoFocus
          />
        </label>
        <div className="actions">
          <button type="submit" className="primary" disabled={sending}>
            {sending ? "Sending..." : "Send Reply"}
          </button>
          <button type="button" onClick={onClose} disabled={sending}>Cancel</button>
        </div>
      </form>
    </div>
  );
}

function InvoiceManageDialog({
  invoice,
  saving,
  deleting,
  onClose,
  onSave,
  onPreview,
  previewing,
  onDelete
}: {
  invoice: InvoiceItem;
  saving: boolean;
  deleting: boolean;
  onClose: () => void;
  onSave: (payload: {
    customerName?: string | null;
    customerEmail?: string | null;
    invoiceNumber?: string | null;
    amount?: number | null;
    dueDate?: string | null;
  }) => void;
  onPreview: () => void;
  previewing: boolean;
  onDelete: () => void;
}) {
  const [customerName, setCustomerName] = useState(invoice.customerName || "");
  const [customerEmail, setCustomerEmail] = useState(invoice.customerEmail || "");
  const [invoiceNumber, setInvoiceNumber] = useState(invoice.invoiceNumber || "");
  const [amount, setAmount] = useState(invoice.amount == null ? "" : String(invoice.amount));
  const [dueDate, setDueDate] = useState(invoice.dueDate || "");

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <div className="modal-card" onClick={(e) => e.stopPropagation()}>
        <h3>Manage Invoice #{invoice.id}</h3>
        {isManualReviewInvoice(invoice) && (
          <div className="review-banner">
            <strong>Manual review required</strong>
            <p>{invoice.processingError || "Please verify OCR extracted fields before sending reminders."}</p>
          </div>
        )}
        <div className="modal-grid">
          <label>
            Customer Name
            <input value={customerName} onChange={(e) => setCustomerName(e.target.value)} />
          </label>
          <label>
            Customer Email
            <input value={customerEmail} onChange={(e) => setCustomerEmail(e.target.value)} />
          </label>
          <label>
            Invoice Number
            <input value={invoiceNumber} onChange={(e) => setInvoiceNumber(e.target.value)} />
          </label>
          <label>
            Amount
            <input value={amount} onChange={(e) => setAmount(e.target.value)} />
          </label>
          <label>
            Due Date (yyyy-MM-dd)
            <input value={dueDate} onChange={(e) => setDueDate(e.target.value)} />
          </label>
        </div>
        <div className="actions">
          <button onClick={onPreview} disabled={previewing}>Preview Email</button>
          <button
            className="primary"
            disabled={saving}
            onClick={() => {
              const parsedAmount = amount.trim() === "" ? null : Number(amount);
              if (parsedAmount !== null && Number.isNaN(parsedAmount)) {
                window.alert("Amount must be a number.");
                return;
              }
              onSave({
                customerName: customerName.trim() || null,
                customerEmail: customerEmail.trim() || null,
                invoiceNumber: invoiceNumber.trim() || null,
                amount: parsedAmount,
                dueDate: dueDate.trim() || null
              });
            }}
          >
            Save Changes
          </button>
          <button onClick={onDelete} disabled={deleting}>Delete Invoice</button>
          <button onClick={onClose}>Close</button>
        </div>
      </div>
    </div>
  );
}

function LicenseGate({
  status,
  onStatusChange
}: {
  status: DesktopLicenseStatus;
  onStatusChange: (status: DesktopLicenseStatus) => void;
}) {
  const [message, setMessage] = useState("");
  const [busy, setBusy] = useState(false);
  const trialExpired = status.status === "TRIAL_EXPIRED";
  const licenseExpired = status.status === "LICENSE_EXPIRED";
  const licenseInvalid = status.status === "LICENSE_INVALID";

  async function startTrial() {
    if (!window.desktopLicense) {
      onStatusChange({
        status: "ACTIVE",
        allowed: true,
        trialStartedAt: null,
        trialExpiresAt: null,
        daysRemaining: null
      });
      return;
    }
    setBusy(true);
    setMessage("");
    try {
      const nextStatus = await window.desktopLicense.startTrial();
      onStatusChange(nextStatus);
      if (!nextStatus.allowed) {
        setMessage("Trial could not be started. Please activate the app.");
      }
    } catch (error) {
      setMessage(extractMessage(error));
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="app-shell license-shell">
      <section className="panel license-panel">
        <div className="license-brand">
          <img src="/collectify-icon.png" alt="" />
          <h1>Collectify</h1>
        </div>
        <p className="panel-subtitle">
          Start a local 15-day trial or activate after payment.
        </p>

        {trialExpired ? (
          <div className="review-banner">
            <strong>Trial expired</strong>
            <p>
              Your 15-day trial has ended. Contact {SUPPORT_EMAIL} to get your signed license file.
            </p>
          </div>
        ) : licenseExpired ? (
          <div className="review-banner">
            <strong>License expired</strong>
            <p>
              Your Collectify license has expired. Contact {SUPPORT_EMAIL} to renew your license file.
            </p>
          </div>
        ) : licenseInvalid ? (
          <div className="review-banner">
            <strong>License invalid</strong>
            <p>
              The stored license could not be verified. Upload your signed Collectify license file again.
            </p>
          </div>
        ) : (
          <div className="license-card">
            <h2>Start Free Trial</h2>
            <p>Use Collectify on this computer for 15 days.</p>
            <button className="primary" onClick={startTrial} disabled={busy}>
              Start 15-day Trial
            </button>
          </div>
        )}

        <LicenseActivationCard status={status} onStatusChange={onStatusChange} />
        {status.trialExpiresAt && (
          <p className="muted">
            Trial expiry: {status.trialExpiresAt}
          </p>
        )}
        {status.licenseCustomer && (
          <p className="muted">
            License: {status.licenseCustomer}
            {status.licensePlan ? ` (${status.licensePlan})` : ""}
            {status.licenseExpiresAt ? `, expires ${status.licenseExpiresAt}` : ""}
          </p>
        )}
        {message && <p className="muted">{message}</p>}
      </section>
    </main>
  );
}

function LicenseActivationCard({
  status,
  onStatusChange,
  compact = false
}: {
  status: DesktopLicenseStatus;
  onStatusChange: (status: DesktopLicenseStatus) => void;
  compact?: boolean;
}) {
  const [message, setMessage] = useState("");
  const [busy, setBusy] = useState(false);
  const [selectedFile, setSelectedFile] = useState<File | null>(null);

  async function activateWithLicenseFile() {
    if (!selectedFile) {
      setMessage("Choose your Collectify license file.");
      return;
    }
    if (!window.desktopLicense) {
      setMessage("Activation is available only in the desktop app.");
      return;
    }
    setBusy(true);
    setMessage("");
    try {
      const licenseText = await selectedFile.text();
      const result = await window.desktopLicense.activateWithLicenseFile(licenseText);
      onStatusChange(result.status);
      setMessage(result.message);
      setSelectedFile(null);
    } catch (error) {
      setMessage(extractMessage(error));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className={`license-card${compact ? " license-card-compact" : ""}`}>
      {!compact && (
        <>
          <h2>Activate with License File</h2>
          <p>
            Upload your signed Collectify license file anytime during trial or after it expires.
          </p>
        </>
      )}
      {!compact && status.status === "ACTIVE" && status.licenseCustomer && (
        <p className="muted">
          Current license: {status.licenseCustomer}
          {status.licensePlan ? ` (${status.licensePlan})` : ""}
          {status.licenseExpiresAt ? `, expires ${status.licenseExpiresAt}` : ""}
        </p>
      )}
      <input
        type="file"
        accept=".json,.license,.collectify-license,application/json"
        onChange={(e) => {
          setSelectedFile(e.target.files?.[0] ?? null);
          setMessage("");
        }}
        disabled={busy}
        aria-label="Upload Collectify license file"
      />
      <button className="primary" onClick={activateWithLicenseFile} disabled={busy || !selectedFile}>
        Upload License
      </button>
      {!compact && <small className="field-hint">Need a license file? Email {SUPPORT_EMAIL}.</small>}
      {message && <p className="muted">{message}</p>}
    </div>
  );
}

function MessagePreviewDialog({ preview, onClose }: { preview: MessagePreview; onClose: () => void }) {
  return (
    <div className="modal-backdrop" onClick={onClose}>
      <div className="modal-card preview-modal" onClick={(e) => e.stopPropagation()}>
        <div className="modal-title-row">
          <div>
            <h3>{preview.messageType === "INVOICE" ? "Invoice Email Preview" : "Reminder Email Preview"}</h3>
            <p className="muted">Invoice #{preview.invoiceId}</p>
          </div>
          <button onClick={onClose}>Close</button>
        </div>
        <div className="preview-meta">
          <span><strong>Subject:</strong> {preview.subject}</span>
          <span><strong>Email tone:</strong> {formatEmailTone(preview.emailTone)}</span>
          {preview.note && <span><strong>Note:</strong> {preview.note}</span>}
        </div>
        <pre className="message-preview-body">{preview.finalBody}</pre>
      </div>
    </div>
  );
}

function CashflowDashboard({ data }: { data: CashflowForecast }) {
  const collectedAmount = Number(data.collectedAmount || 0);
  const projectedAmount = Number(data.projectedAmount || 0);
  const pendingAmount = Number(data.pendingAmount || 0);
  const totalAmount = collectedAmount + projectedAmount + pendingAmount;
  const collectedPercent = totalAmount > 0 ? Math.round((collectedAmount / totalAmount) * 100) : 0;
  const projectedPercent = totalAmount > 0 ? Math.round((projectedAmount / totalAmount) * 100) : 0;
  const pendingPercent = totalAmount > 0 ? Math.max(0, 100 - collectedPercent - projectedPercent) : 0;
  const donutStyle = {
    background: totalAmount > 0
      ? `conic-gradient(#22c55e 0 ${collectedPercent}%, #38bdf8 ${collectedPercent}% ${collectedPercent + projectedPercent}%, #ef4444 ${collectedPercent + projectedPercent}% 100%)`
      : "conic-gradient(#64748b 0 100%)"
  };

  return (
    <div className="cashflow-dashboard">
      <section className="cashflow-summary">
        <div className="cashflow-donut" style={donutStyle} aria-label={`${collectedPercent}% collected`}>
          <div className="cashflow-donut-center">
            <strong>{collectedPercent}%</strong>
            <span>Collected</span>
          </div>
        </div>
        <div className="cashflow-metrics">
          <article className="cashflow-metric collected">
            <span>Collected</span>
            <strong>{formatAmount(collectedAmount)}</strong>
            <small>{data.collectedInvoiceCount} invoices ({collectedPercent}%)</small>
          </article>
          <article className="cashflow-metric pending">
            <span>Not collected</span>
            <strong>{formatAmount(pendingAmount)}</strong>
            <small>{data.pendingInvoiceCount} invoices ({pendingPercent}%)</small>
          </article>
          <article className="cashflow-metric projected">
            <span>Will be collected</span>
            <strong>{formatAmount(projectedAmount)}</strong>
            <small>{data.projectedInvoiceCount} promises/info ({projectedPercent}%)</small>
          </article>
          <article className="cashflow-metric total">
            <span>Total in view</span>
            <strong>{formatAmount(totalAmount)}</strong>
            <small>{formatCashflowWindow(data.fromDate, data.toDate)}</small>
          </article>
        </div>
      </section>
      <div className="table-wrap">
        <table className="cashflow-table">
          <thead>
            <tr>
              <th>Bucket</th>
              <th>Collected</th>
              <th>Will Be Collected</th>
              <th>Not Collected</th>
              <th>Total</th>
            </tr>
          </thead>
          <tbody>
            {data.points.map((point) => (
              <tr key={point.bucket}>
                <td>{point.bucket}</td>
                <td className="amount-collected">
                  {formatAmount(point.collectedAmount)} ({point.collectedInvoiceCount})
                </td>
                <td className="amount-projected">
                  {formatAmount(point.projectedAmount)} ({point.projectedInvoiceCount})
                </td>
                <td className="amount-pending">
                  {formatAmount(point.pendingAmount)} ({point.pendingInvoiceCount})
                </td>
                <td>
                  {formatAmount(
                    Number(point.collectedAmount || 0)
                    + Number(point.projectedAmount || 0)
                    + Number(point.pendingAmount || 0)
                  )}
                </td>
              </tr>
            ))}
            {data.points.length === 0 && (
              <tr>
                <td colSpan={5} className="muted">No invoices available for this cashflow filter.</td>
              </tr>
            )}
          </tbody>
        </table>
      </div>
    </div>
  );
}

const MAX_EXTRACTION_HINTS_CHARS = 4000;
const MAX_EXTRACTION_LABEL_CHARS = 500;
const REMINDER_SEND_TIME_OPTIONS = Array.from(
  { length: 48 },
  (_, slot) => `${String(Math.floor(slot / 2)).padStart(2, "0")}:${slot % 2 === 0 ? "00" : "30"}`
);

function NotificationSettingsForm({
  initial,
  loading,
  onSave
}: {
  initial: NotificationSettings;
  loading: boolean;
  onSave: (payload: Parameters<typeof updateNotificationSettings>[0]) => void;
}) {
  const [fromEmail, setFromEmail] = useState(initial.fromEmail || "");
  const [reminderDaysBeforeDue, setReminderDaysBeforeDue] = useState(initial.reminderDaysBeforeDue);
  const [reminderIntervalDays, setReminderIntervalDays] = useState(initial.reminderIntervalDays);
  const [reminderSendTime, setReminderSendTime] = useState(initial.reminderSendTime || "09:00");
  const [reminderTimeZone, setReminderTimeZone] = useState(initial.reminderTimeZone || "");
  const [paymentBaseUrl, setPaymentBaseUrl] = useState(initial.paymentBaseUrl || "");
  const [smtpUsername, setSmtpUsername] = useState(initial.smtpUsername || "");
  const [smtpPassword, setSmtpPassword] = useState("");
  const [clearSmtpPassword, setClearSmtpPassword] = useState(false);
  const [emailTone, setEmailTone] = useState<EmailTone>(initial.emailTone ?? "PROFESSIONAL");
  const [extractionHints, setExtractionHints] = useState(initial.extractionHints ?? "");
  const [labelDueDate, setLabelDueDate] = useState(initial.extractionLabelDueDate ?? "");
  const [labelInvoiceNumber, setLabelInvoiceNumber] = useState(initial.extractionLabelInvoiceNumber ?? "");
  const [labelAmount, setLabelAmount] = useState(initial.extractionLabelAmount ?? "");

  useEffect(() => {
    setFromEmail(initial.fromEmail || "");
    setReminderDaysBeforeDue(initial.reminderDaysBeforeDue);
    setReminderIntervalDays(initial.reminderIntervalDays);
    setReminderSendTime(initial.reminderSendTime || "09:00");
    setReminderTimeZone(initial.reminderTimeZone || "");
    setPaymentBaseUrl(initial.paymentBaseUrl || "");
    setSmtpUsername(initial.smtpUsername || "");
    setSmtpPassword("");
    setClearSmtpPassword(false);
    setEmailTone(initial.emailTone ?? "PROFESSIONAL");
    setExtractionHints(initial.extractionHints ?? "");
    setLabelDueDate(initial.extractionLabelDueDate ?? "");
    setLabelInvoiceNumber(initial.extractionLabelInvoiceNumber ?? "");
    setLabelAmount(initial.extractionLabelAmount ?? "");
  }, [initial]);

  return (
    <form
      className="settings-form"
      onSubmit={(e) => {
        e.preventDefault();
        if (clearSmtpPassword) {
          const confirmed = window.confirm(
            "This will remove the saved email password. Outbound emails will fail until you enter a new password and save settings. Continue?"
          );
          if (!confirmed) {
            return;
          }
        }
        onSave({
          fromEmail: fromEmail || null,
          reminderDaysBeforeDue,
          reminderIntervalDays,
          schedulerEnabled: true,
          includeOverdueInvoices: false,
          reminderSendTime,
          reminderTimeZone: reminderTimeZone.trim(),
          paymentBaseUrl: paymentBaseUrl.trim() === "" ? null : paymentBaseUrl.trim(),
          smtpUsername: smtpUsername || null,
          smtpPassword: smtpPassword || undefined,
          clearSmtpPassword,
          emailTone,
          extractionHints: extractionHints.trim() === "" ? null : extractionHints,
          extractionLabelDueDate: labelDueDate.trim() === "" ? null : labelDueDate,
          extractionLabelInvoiceNumber: labelInvoiceNumber.trim() === "" ? null : labelInvoiceNumber,
          extractionLabelAmount: labelAmount.trim() === "" ? null : labelAmount
        });
        setSmtpPassword("");
      }}
    >
      <label>
        Your name for email sign-off
        <input value={fromEmail} onChange={(e) => setFromEmail(e.target.value)} placeholder="Rajeswari Mohan" />
      </label>
      <label>
        First reminder (days before due)
        <input
          type="number"
          min={0}
          max={90}
          value={reminderDaysBeforeDue}
          onChange={(e) => setReminderDaysBeforeDue(Number(e.target.value || 0))}
        />
      </label>
      <label>
        Repeat reminder every N days
        <input
          type="number"
          min={0}
          max={30}
          value={reminderIntervalDays}
          onChange={(e) => setReminderIntervalDays(Number(e.target.value || 0))}
        />
        <small className="field-hint">Use 0 to send only the first reminder and never repeat automatically.</small>
      </label>
      <label>
        Daily send time
        <select
          value={reminderSendTime}
          onChange={(e) => setReminderSendTime(e.target.value)}
        >
          {!REMINDER_SEND_TIME_OPTIONS.includes(reminderSendTime) && (
            <option value={reminderSendTime}>{reminderSendTime}</option>
          )}
          {REMINDER_SEND_TIME_OPTIONS.map((value) => (
            <option key={value} value={value}>
              {value}
            </option>
          ))}
        </select>
      </label>
      <label>
        Time zone
        <input
          value={reminderTimeZone}
          onChange={(e) => setReminderTimeZone(e.target.value)}
          placeholder="Asia/Kolkata"
        />
      </label>
      <label>
        Payment page URL (optional)
        <input
          value={paymentBaseUrl}
          onChange={(e) => setPaymentBaseUrl(e.target.value)}
          placeholder="https://your-domain.com"
        />
      </label>
      <label>
        Email account used to send reminders
        <input value={smtpUsername} onChange={(e) => setSmtpUsername(e.target.value)} placeholder="name@company.com" />
      </label>
      <label>
        Email password {initial.smtpPasswordConfigured ? "(saved)" : "(not saved)"}
        <input type="password" value={smtpPassword} onChange={(e) => setSmtpPassword(e.target.value)} placeholder="Enter email password to update" />
      </label>
      <label className="checkbox-field">
        <input type="checkbox" checked={clearSmtpPassword} onChange={(e) => setClearSmtpPassword(e.target.checked)} />
        Remove saved email password
      </label>
      <label>
        Email tone
        <select
          value={emailTone}
          onChange={(e) => setEmailTone(e.target.value as EmailTone)}
        >
          <option value="PROFESSIONAL">Professional</option>
          <option value="FRIENDLY">Friendly</option>
          <option value="FIRM">Firm</option>
        </select>
      </label>

      <div className="settings-field-wide settings-extraction-block">
        <h3 className="settings-subheading">
          Invoice field hints (optional)
        </h3>
        <p className="field-hint settings-extraction-intro">
          Use comma-separated label options if your invoices use different headings (example: "Invoice #, Invoice Number").
        </p>
        <div className="settings-label-grid">
          <label>
            Due date labels
            <input
              value={labelDueDate}
              maxLength={MAX_EXTRACTION_LABEL_CHARS}
              onChange={(e) => setLabelDueDate(e.target.value)}
              placeholder='e.g. "Due Date, Payment Due"'
            />
          </label>
          <label>
            Invoice number labels
            <input
              value={labelInvoiceNumber}
              maxLength={MAX_EXTRACTION_LABEL_CHARS}
              onChange={(e) => setLabelInvoiceNumber(e.target.value)}
              placeholder='e.g. "Invoice #, Invoice Number"'
            />
          </label>
          <label>
            Amount labels
            <input
              value={labelAmount}
              maxLength={MAX_EXTRACTION_LABEL_CHARS}
              onChange={(e) => setLabelAmount(e.target.value)}
              placeholder='e.g. "Amount Due, Total Amount"'
            />
          </label>
        </div>
      </div>

      <label className="settings-field-wide">
        Extra notes (optional)
        <textarea
          className="settings-textarea settings-textarea-short"
          value={extractionHints}
          maxLength={MAX_EXTRACTION_HINTS_CHARS}
          onChange={(e) => setExtractionHints(e.target.value)}
          rows={4}
          spellCheck={true}
          placeholder={
            "Example: Currency is EUR; vendor name appears at top."
          }
        />
        <small className="field-hint">
          Optional. Add only if extraction needs extra guidance.
        </small>
      </label>
      <button className="primary" disabled={loading}>
        Save
      </button>
    </form>
  );
}

function InvoiceTable({
  rows,
  selectedIds,
  onSelectedIdsChange,
  onManage,
}: {
  rows: InvoiceItem[];
  selectedIds: number[];
  onSelectedIdsChange: (ids: number[]) => void;
  onManage: (row: InvoiceItem) => void;
}) {
  const allIds = rows.map((row) => row.id);
  const allSelected = allIds.length > 0 && allIds.every((id) => selectedIds.includes(id));

  return (
    <div className="table-wrap">
      <table className="invoice-table">
        <thead>
          <tr>
            <th>
              <input
                type="checkbox"
                checked={allSelected}
                onChange={(e) => onSelectedIdsChange(e.target.checked ? allIds : [])}
              />
            </th>
            <th>Customer Name</th>
            <th>Invoice #</th>
            <th>Amount</th>
            <th>Due</th>
            <th>Status</th>
            <th>Paid At</th>
            <th>Response At</th>
            <th>Actions</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <tr key={row.id}>
              <td>
                <input
                  type="checkbox"
                  checked={selectedIds.includes(row.id)}
                  onChange={(e) => {
                    if (e.target.checked) {
                      onSelectedIdsChange([...new Set([...selectedIds, row.id])]);
                    } else {
                      onSelectedIdsChange(selectedIds.filter((id) => id !== row.id));
                    }
                  }}
                />
              </td>
              <td>{row.customerName || "-"}</td>
              <td>{row.invoiceNumber || "-"}</td>
              <td>{formatAmount(row.amount)}</td>
              <td>{row.dueDate || "-"}</td>
              <td>
                <span className={`status-badge ${businessStatusBadgeClass(row)}`}>
                  {formatInvoiceStatusLabel(row)}
                </span>
              </td>
              <td>{formatDateTime(row.paidAt)}</td>
              <td>{formatDateTime(row.responseReceivedAt)}</td>
              <td className="actions action-cell">
                <button onClick={() => onManage(row)}>
                  Manage
                </button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function BatchTable({ rows }: { rows: BatchItem[] }) {
  return (
    <div className="table-wrap">
      <table className="batch-table">
        <thead>
          <tr>
            <th>Batch ID</th>
            <th>File</th>
            <th>Status</th>
            <th>Total</th>
            <th>Processed</th>
            <th>Success</th>
            <th>Failed</th>
            <th>Created</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <tr key={row.id}>
              <td>{row.id}</td>
              <td>{row.originalZipName}</td>
              <td>
                <span className={`status-badge status-${row.status.toLowerCase()}`}>{row.status}</span>
              </td>
              <td>{row.totalFiles}</td>
              <td>{row.processedFiles}</td>
              <td>{row.successFiles}</td>
              <td>{row.failedFiles}</td>
              <td>{formatDateTime(row.createdAt)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function Pagination({
  page,
  totalPages,
  onPrev,
  onNext
}: {
  page: number;
  totalPages: number;
  onPrev: () => void;
  onNext: () => void;
}) {
  return (
    <div className="pagination">
      <button onClick={onPrev} disabled={page <= 0}>Previous</button>
      <span>Page {totalPages === 0 ? 0 : page + 1} / {totalPages}</span>
      <button onClick={onNext} disabled={totalPages === 0 || page + 1 >= totalPages}>Next</button>
    </div>
  );
}

function formatInvoiceStatusLabel(row: InvoiceItem) {
  const status = deriveBusinessStatus(row);
  switch (status) {
    case "EXTRACTING":
      return "EXTRACTING";
    case "READY":
      return "READY";
    case "REMINDER_ACTIVE":
      return "REMINDER ACTIVE";
    case "OVERDUE":
      return "OVERDUE";
    case "PAID":
      return "PAID";
    case "STOPPED":
      return "STOPPED";
    case "MANUAL_REVIEW":
      return "MANUAL REVIEW";
    case "NEEDS_ATTENTION":
      return "NEEDS ATTENTION";
    default:
      return "READY";
  }
}

function businessStatusBadgeClass(row: InvoiceItem) {
  const status = deriveBusinessStatus(row);
  if (status === "EXTRACTING") {
    return "status-pending";
  }
  if (status === "READY" || status === "REMINDER_ACTIVE") {
    return "status-processed";
  }
  if (status === "OVERDUE") {
    return "status-overdue";
  }
  if (status === "PAID") {
    return "status-paid";
  }
  if (status === "STOPPED") {
    return "status-stopped";
  }
  if (status === "MANUAL_REVIEW") {
    return "status-error";
  }
  return "status-error";
}

function deriveBusinessStatus(row: InvoiceItem): BusinessInvoiceStatus {
  if (row.status === "PAID" || Boolean(row.paidAt)) {
    return "PAID";
  }
  if (row.responseReceivedAt) {
    return "STOPPED";
  }
  if (isManualReviewInvoice(row)) {
    return "MANUAL_REVIEW";
  }
  if (row.status === "ERROR") {
    return "NEEDS_ATTENTION";
  }
  if (row.status === "PENDING" || row.status === "UPLOADED") {
    return "EXTRACTING";
  }
  if (row.status === "OVERDUE" || isPastDue(row.dueDate)) {
    return "OVERDUE";
  }
  if (row.lastReminderSentOn) {
    return "REMINDER_ACTIVE";
  }
  return "READY";
}

function isManualReviewInvoice(row: InvoiceItem) {
  return row.status === "ERROR" && (row.processingError || "").startsWith("Manual review required:");
}

function isProcessingInvoice(row: InvoiceItem) {
  return row.status === "PENDING" || row.status === "UPLOADED";
}

function isPastDue(dueDate: string | null) {
  if (!dueDate) {
    return false;
  }
  const parsed = new Date(`${dueDate}T00:00:00`);
  if (Number.isNaN(parsed.getTime())) {
    return false;
  }
  const today = new Date();
  today.setHours(0, 0, 0, 0);
  return parsed.getTime() < today.getTime();
}

function getCashflowDateWindow(range: CashflowDateRange): { fromDate?: string; toDate?: string } {
  if (range === "ALL") {
    return {};
  }

  const today = new Date();
  today.setHours(0, 0, 0, 0);
  if (range === "NEXT_30_DAYS") {
    const end = new Date(today);
    end.setDate(end.getDate() + 30);
    return { fromDate: formatDateForApi(today), toDate: formatDateForApi(end) };
  }
  if (range === "THIS_YEAR") {
    return {
      fromDate: formatDateForApi(new Date(today.getFullYear(), 0, 1)),
      toDate: formatDateForApi(new Date(today.getFullYear(), 11, 31))
    };
  }
  if (range === "THIS_QUARTER") {
    const quarterStartMonth = Math.floor(today.getMonth() / 3) * 3;
    return {
      fromDate: formatDateForApi(new Date(today.getFullYear(), quarterStartMonth, 1)),
      toDate: formatDateForApi(new Date(today.getFullYear(), quarterStartMonth + 3, 0))
    };
  }
  return {
    fromDate: formatDateForApi(new Date(today.getFullYear(), today.getMonth(), 1)),
    toDate: formatDateForApi(new Date(today.getFullYear(), today.getMonth() + 1, 0))
  };
}

function getLastSevenDaysDateWindow() {
  const today = new Date();
  today.setHours(0, 0, 0, 0);
  const sevenDaysAgo = new Date(today);
  sevenDaysAgo.setDate(sevenDaysAgo.getDate() - 6);
  return {
    fromDate: formatDateForApi(sevenDaysAgo),
    toDate: formatDateForApi(today)
  };
}

function isResponseDateRangeValid(fromDate: string, toDate: string) {
  if (!fromDate || !toDate) {
    return true;
  }
  const from = new Date(`${fromDate}T00:00:00`);
  const to = new Date(`${toDate}T00:00:00`);
  if (Number.isNaN(from.getTime()) || Number.isNaN(to.getTime())) {
    return false;
  }
  if (from.getTime() > to.getTime()) {
    return false;
  }
  const days = Math.floor((to.getTime() - from.getTime()) / 86_400_000);
  return days <= 31;
}

function assertResponseDateRange(fromDate: string, toDate: string) {
  if (!isResponseDateRangeValid(fromDate, toDate)) {
    throw new Error("Choose a valid response date range up to 31 days.");
  }
}

function getInvoiceSortParams(sort: InvoiceSortOption) {
  if (sort === "due_asc") {
    return { sortBy: "dueDate", sortDir: "asc" };
  }
  if (sort === "due_desc") {
    return { sortBy: "dueDate", sortDir: "desc" };
  }
  if (sort === "paid_asc") {
    return { sortBy: "paidAt", sortDir: "asc" };
  }
  if (sort === "paid_desc") {
    return { sortBy: "paidAt", sortDir: "desc" };
  }
  return { sortBy: "id", sortDir: "desc" };
}

function formatDateForApi(date: Date) {
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, "0")}-${String(date.getDate()).padStart(2, "0")}`;
}

function formatCashflowWindow(fromDate: string | null, toDate: string | null) {
  if (!fromDate && !toDate) {
    return "All invoice dates";
  }
  if (fromDate && toDate) {
    return `${fromDate} to ${toDate}`;
  }
  if (fromDate) {
    return `From ${fromDate}`;
  }
  return `Until ${toDate}`;
}

function formatResponseStatus(status: InboundEmailResponseItem["status"]) {
  if (status === "NEW") {
    return "New";
  }
  return "Replied";
}

function formatResponseType(type: InboundEmailResponseItem["responseType"]) {
  if (type === "PROMISE_TO_PAY") {
    return "Promise to Pay";
  }
  return type
    .toLowerCase()
    .replace(/_/g, " ")
    .replace(/\b\w/g, (char) => char.toUpperCase());
}

function formatAmount(amount: number | null) {
  if (amount === null || Number.isNaN(amount)) {
    return "-";
  }
  return new Intl.NumberFormat(undefined, {
    style: "currency",
    currency: "INR",
    maximumFractionDigits: 2
  }).format(amount);
}

function formatDateTime(value: string | null) {
  if (!value) {
    return "-";
  }
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) {
    return value;
  }
  return date.toLocaleString();
}

function refreshAll(queryClient: ReturnType<typeof useQueryClient>) {
  queryClient.invalidateQueries({ queryKey: ["invoices"] });
  queryClient.invalidateQueries({ queryKey: ["batches"] });
  queryClient.invalidateQueries({ queryKey: ["cashflow"] });
}

function showError(error: unknown) {
  window.alert(extractMessage(error));
}

function formatInboxSyncSuccess(data: {
  imported: number;
  reclassified?: number;
  paidInvoices?: number;
  skippedNonCustomer?: number;
  skippedOutOfRange?: number;
  message?: string;
}) {
  if (data.message) {
    return data.message;
  }
  const reclassified = data.reclassified ?? 0;
  const paidInvoices = data.paidInvoices ?? 0;
  const skippedOutOfRange = data.skippedOutOfRange ?? 0;
  const hasCustomerUpdates = data.imported > 0 || reclassified > 0 || paidInvoices > 0;
  if (!hasCustomerUpdates) {
    if (skippedOutOfRange > 0) {
      return `Inbox checked. No new customer replies found. ${skippedOutOfRange} email(s) were outside the selected date range.`;
    }
    return "Inbox checked. No new customer replies found for the selected dates.";
  }
  const parts = [];
  if (data.imported > 0) {
    parts.push(`${data.imported} new customer repl${data.imported === 1 ? "y" : "ies"}`);
  }
  if (reclassified > 0) {
    parts.push(`${reclassified} existing repl${reclassified === 1 ? "y was" : "ies were"} updated`);
  }
  if (paidInvoices > 0) {
    parts.push(`${paidInvoices} invoice${paidInvoices === 1 ? " was" : "s were"} marked paid`);
  }
  if (skippedOutOfRange > 0) {
    parts.push(`${skippedOutOfRange} email${skippedOutOfRange === 1 ? " was" : "s were"} outside the selected date range`);
  }
  return `Inbox checked. ${parts.join(". ")}.`;
}

function formatInboxSyncError(error: unknown) {
  const message = extractMessage(error).toLowerCase();
  if (
    message.includes("failed to sync inbox") ||
    message.includes("imap") ||
    message.includes("timeout") ||
    message.includes("couldn't connect")
  ) {
    return "We could not check your inbox right now. Please try again in a few minutes, or check your email connection in Automation Settings.";
  }
  return "Inbox sync could not be completed. Please try again.";
}

function showBatchZipUploadError(error: unknown) {
  window.alert(extractBatchZipMessage(error));
}

function extractMessage(error: unknown): string {
  const anyErr = error as { response?: { data?: { message?: string } }; message?: string };
  return anyErr?.response?.data?.message || anyErr?.message || "Request failed";
}

function extractBatchZipMessage(error: unknown): string {
  const anyErr = error as {
    response?: {
      data?: {
        message?: string;
        invalidEntries?: string[];
        totalInvalidEntries?: number;
      };
    };
    message?: string;
  };
  const data = anyErr?.response?.data;
  const base = data?.message || anyErr?.message || "Request failed";
  return formatZipRejectionForAlert(base, data?.invalidEntries, data?.totalInvalidEntries);
}

function formatEmailTone(tone: EmailTone) {
  return tone.charAt(0) + tone.slice(1).toLowerCase();
}

export default App;
