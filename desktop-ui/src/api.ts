import axios from "axios";

export type InvoiceStatus = "UPLOADED" | "PROCESSED" | "PENDING" | "PAID" | "OVERDUE" | "ERROR";
export type BatchStatus = "RECEIVED" | "PROCESSING" | "COMPLETED" | "PARTIAL_FAILED" | "FAILED";

export interface PageResponse<T> {
  items: T[];
  totalElements: number;
  totalPages: number;
  page: number;
  size: number;
}

export interface InvoiceItem {
  id: number;
  customerName: string | null;
  invoiceNumber: string | null;
  customerEmail: string | null;
  amount: number | null;
  dueDate: string | null;
  lastReminderSentOn: string | null;
  status: InvoiceStatus;
  paymentLink: string | null;
  paymentReference: string | null;
  paidAt: string | null;
  responseReceivedAt: string | null;
  processingError: string | null;
  batchId: number | null;
}

export interface BatchItem {
  id: number;
  originalZipName: string;
  totalFiles: number;
  processedFiles: number;
  successFiles: number;
  failedFiles: number;
  importedMappings: number;
  status: BatchStatus;
  errorMessage: string | null;
  createdAt: string | null;
  completedAt: string | null;
}

export interface NotificationSettings {
  fromEmail: string | null;
  emailDeliveryMode: "AUTO" | "SMTP" | "LOG_ONLY";
  reminderDaysBeforeDue: number;
  reminderIntervalDays: number;
  schedulerEnabled: boolean;
  includeOverdueInvoices: boolean;
  reminderSendTime: string;
  reminderTimeZone: string;
  paymentBaseUrl: string | null;
  smtpHost: string | null;
  smtpPort: number | null;
  smtpUsername: string | null;
  smtpPasswordConfigured: boolean;
  /** Optional free-form lines after structured label hints (same JSON output schema). */
  extractionHints: string;
  /** How the due date appears (e.g. "Payment due", "Due date"). */
  extractionLabelDueDate: string;
  /** How the invoice reference appears (e.g. "Invoice #", "Document no."). */
  extractionLabelInvoiceNumber: string;
  /** How total amount appears (e.g. "Amount Due", "Grand Total"). */
  extractionLabelAmount: string;
  /** Tone used to select deterministic outbound email templates. */
  emailTone: "PROFESSIONAL" | "FRIENDLY" | "FIRM";
}

export interface UpdateNotificationSettingsPayload {
  fromEmail?: string | null;
  emailDeliveryMode?: "AUTO" | "SMTP" | "LOG_ONLY";
  reminderDaysBeforeDue?: number;
  reminderIntervalDays?: number;
  schedulerEnabled?: boolean;
  includeOverdueInvoices?: boolean;
  reminderSendTime?: string | null;
  reminderTimeZone?: string | null;
  paymentBaseUrl?: string | null;
  smtpHost?: string | null;
  smtpPort?: number | null;
  smtpUsername?: string | null;
  smtpPassword?: string;
  clearSmtpPassword?: boolean;
  extractionHints?: string | null;
  extractionLabelDueDate?: string | null;
  extractionLabelInvoiceNumber?: string | null;
  extractionLabelAmount?: string | null;
  emailTone?: "PROFESSIONAL" | "FRIENDLY" | "FIRM";
}

export interface MessagePreview {
  invoiceId: number;
  messageType: "INVOICE" | "REMINDER";
  subject: string;
  templateWithPlaceholders: string;
  baseBody: string;
  finalBody: string;
  emailTone: "PROFESSIONAL" | "FRIENDLY" | "FIRM";
  note: string;
}

export interface CustomerMappingItem {
  id: number;
  customerName: string | null;
  email: string;
  sourceFileName: string | null;
  updatedAt: string | null;
}

export interface InboundEmailResponseItem {
  id: number;
  invoiceId: number | null;
  customerName: string | null;
  fromEmail: string;
  subject: string | null;
  bodyPreview: string | null;
  responseType: "PROMISE_TO_PAY" | "QUERY" | "EXCUSE" | "DISPUTE" | "INFO" | "OTHER";
  status: "NEW" | "REPLIED";
  receivedAt: string | null;
  repliedAt: string | null;
}

export interface CashflowPoint {
  bucket: string;
  collectedAmount: number;
  projectedAmount: number;
  pendingAmount: number;
  collectedInvoiceCount: number;
  projectedInvoiceCount: number;
  pendingInvoiceCount: number;
}

export interface CashflowForecast {
  period: "DAY" | "WEEK" | "MONTH";
  fromDate: string | null;
  toDate: string | null;
  collectedAmount: number;
  projectedAmount: number;
  pendingAmount: number;
  collectedInvoiceCount: number;
  projectedInvoiceCount: number;
  pendingInvoiceCount: number;
  points: CashflowPoint[];
}

const API_BASE_URL = window.desktopConfig?.apiBaseUrl || "http://localhost:8080";

export const apiClient = axios.create({
  baseURL: API_BASE_URL,
  timeout: 45000
});

export async function fetchInvoices(params: Record<string, string | number | undefined>) {
  const res = await apiClient.get<PageResponse<InvoiceItem>>("/invoices", { params });
  return res.data;
}

export async function fetchCashflowForecast(
  period: "DAY" | "WEEK" | "MONTH",
  fromDate?: string,
  toDate?: string
) {
  const res = await apiClient.get<CashflowForecast>("/invoices/cashflow", {
    params: { period, fromDate, toDate }
  });
  return res.data;
}

export async function fetchBatches(params: Record<string, string | number | undefined>) {
  const res = await apiClient.get<PageResponse<BatchItem>>("/batches", { params });
  return res.data;
}

export async function uploadMappingFile(mappingFile: File) {
  const form = new FormData();
  form.append("mappingFile", mappingFile);
  const res = await apiClient.post("/invoices/mappings/upload", form);
  return res.data as { status: string; imported: number };
}

export async function uploadInvoiceFile(file: File) {
  const form = new FormData();
  form.append("file", file);
  const res = await apiClient.post<InvoiceItem>("/invoices/upload", form);
  return res.data;
}

export async function uploadBatchZip(invoicesZip: File, mappingFile?: File) {
  const form = new FormData();
  form.append("invoicesZip", invoicesZip);
  if (mappingFile) {
    form.append("mappingFile", mappingFile);
  }
  const res = await apiClient.post<BatchItem>("/invoices/batch/upload", form);
  return res.data;
}

export async function markInvoicePaid(invoiceId: number, paymentReference?: string) {
  const params = paymentReference ? { paymentReference } : undefined;
  const res = await apiClient.post<InvoiceItem>(`/invoices/${invoiceId}/mark-paid`, null, { params });
  return res.data;
}

export async function markInvoiceResponse(invoiceId: number) {
  const res = await apiClient.post<InvoiceItem>(`/invoices/${invoiceId}/mark-response`);
  return res.data;
}

export async function sendInvoice(invoiceId: number, email?: string) {
  const params = email ? { email } : undefined;
  const res = await apiClient.post(`/invoices/${invoiceId}/send`, null, { params });
  return res.data;
}

export async function updateInvoice(
  invoiceId: number,
  payload: {
    customerName?: string | null;
    customerEmail?: string | null;
    invoiceNumber?: string | null;
    amount?: number | null;
    dueDate?: string | null;
  }
) {
  const res = await apiClient.put<InvoiceItem>(`/invoices/${invoiceId}`, payload);
  return res.data;
}

export async function deleteInvoice(invoiceId: number) {
  await apiClient.delete(`/invoices/${invoiceId}`);
}

export async function sendDueRemindersNow() {
  const res = await apiClient.post<{ status: string; sent: number }>("/invoices/reminders/send");
  return res.data;
}

export async function sendOverdueRemindersNow() {
  const res = await apiClient.post<{ status: string; sent: number }>("/invoices/reminders/send-overdue");
  return res.data;
}

export async function previewMessage(invoiceId: number, type: "INVOICE" | "REMINDER" = "INVOICE") {
  const res = await apiClient.get<MessagePreview>(`/invoices/${invoiceId}/message-preview`, {
    params: { type }
  });
  return res.data;
}

export async function fetchNotificationSettings() {
  const res = await apiClient.get<NotificationSettings>("/settings/notifications");
  return res.data;
}

export async function updateNotificationSettings(payload: UpdateNotificationSettingsPayload) {
  const res = await apiClient.put<NotificationSettings>("/settings/notifications", payload);
  return res.data;
}

export async function fetchCustomers(params: Record<string, string | number | undefined>) {
  const res = await apiClient.get<PageResponse<CustomerMappingItem>>("/customers", { params });
  return res.data;
}

export async function createCustomer(payload: {
  customerName?: string | null;
  email: string;
}) {
  const res = await apiClient.post<CustomerMappingItem>("/customers", payload);
  return res.data;
}

export async function updateCustomer(id: number, payload: {
  customerName?: string | null;
  email: string;
}) {
  const res = await apiClient.put<CustomerMappingItem>(`/customers/${id}`, payload);
  return res.data;
}

export async function deleteCustomer(id: number) {
  await apiClient.delete(`/customers/${id}`);
}

export async function fetchInboundResponses(params: Record<string, string | number | undefined>) {
  const res = await apiClient.get<PageResponse<InboundEmailResponseItem>>("/responses", { params });
  return res.data;
}

export async function syncInboundResponses(params?: { fromDate?: string; toDate?: string }) {
  const res = await apiClient.post<{
    status: string;
    imported: number;
    reclassified?: number;
    paidInvoices?: number;
    skippedNonCustomer?: number;
    skippedOutOfRange?: number;
    message?: string;
  }>("/responses/sync", null, { params, timeout: 120000 });
  return res.data;
}

export async function replyToInboundResponse(id: number, body: string) {
  const res = await apiClient.post<InboundEmailResponseItem>(`/responses/${id}/reply`, { body });
  return res.data;
}
