package com.invoicechaser.config;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.context.event.EventListener;

@Component
public class SqliteSchemaInitializer {

    private final JdbcTemplate jdbcTemplate;

    public SqliteSchemaInitializer(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @EventListener(ApplicationStartedEvent.class)
    public void initSchema() {
        runWithRetry("ALTER TABLE invoices ADD COLUMN original_file_name varchar(255)");
        runWithRetry("ALTER TABLE invoices ADD COLUMN customer_uid varchar(255)");
        runWithRetry("ALTER TABLE invoices ADD COLUMN customer_name varchar(255)");
        runWithRetry("ALTER TABLE invoices ADD COLUMN invoice_number varchar(255)");
        runWithRetry("ALTER TABLE invoices ADD COLUMN batch_id bigint");
        runWithRetry("ALTER TABLE invoices ADD COLUMN payment_token varchar(255)");
        runWithRetry("ALTER TABLE invoices ADD COLUMN payment_link varchar(255)");
        runWithRetry("ALTER TABLE invoices ADD COLUMN payment_reference varchar(255)");
        runWithRetry("ALTER TABLE invoices ADD COLUMN paid_at datetime");
        runWithRetry("ALTER TABLE invoices ADD COLUMN response_received_at datetime");
        runWithRetry(
                "CREATE TABLE IF NOT EXISTS invoice_batches (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                        "original_zip_name varchar(255)," +
                        "total_files integer," +
                        "processed_files integer," +
                        "success_files integer," +
                        "failed_files integer," +
                        "imported_mappings integer," +
                        "error_message varchar(2000)," +
                        "created_at datetime," +
                        "completed_at datetime," +
                        "status varchar(255)" +
                        ")"
        );
        ensureCustomerEmailMappingsTable();
        runWithRetry(
                "CREATE TABLE IF NOT EXISTS notification_settings (" +
                        "id INTEGER PRIMARY KEY," +
                        "from_email varchar(255)," +
                        "email_delivery_mode varchar(64)," +
                        "reminder_days_before_due integer," +
                        "reminder_interval_days integer," +
                        "scheduler_enabled boolean," +
                        "reminder_send_time varchar(16)," +
                        "reminder_time_zone varchar(64)," +
                        "smtp_host varchar(255)," +
                        "smtp_port integer," +
                        "smtp_username varchar(255)," +
                        "smtp_password_encrypted varchar(4096)," +
                        "updated_at datetime" +
                        ")"
        );
        runWithRetry("CREATE INDEX IF NOT EXISTS idx_invoices_status ON invoices(status)");
        runWithRetry("CREATE INDEX IF NOT EXISTS idx_invoices_due_date ON invoices(due_date)");
        runWithRetry("CREATE INDEX IF NOT EXISTS idx_invoices_customer_uid ON invoices(customer_uid)");
        runWithRetry("CREATE INDEX IF NOT EXISTS idx_invoices_batch_id ON invoices(batch_id)");
        runWithRetry("CREATE INDEX IF NOT EXISTS idx_batches_status ON invoice_batches(status)");
        runWithRetry("CREATE INDEX IF NOT EXISTS idx_batches_created_at ON invoice_batches(created_at)");
        runWithRetry("ALTER TABLE notification_settings ADD COLUMN extraction_hints varchar(4000)");
        runWithRetry("ALTER TABLE notification_settings ADD COLUMN extraction_label_due_date varchar(500)");
        runWithRetry("ALTER TABLE notification_settings ADD COLUMN extraction_label_invoice_number varchar(500)");
        runWithRetry("ALTER TABLE notification_settings ADD COLUMN extraction_label_amount varchar(500)");
        runWithRetry("ALTER TABLE notification_settings ADD COLUMN ai_message_polish_enabled boolean");
        runWithRetry("ALTER TABLE notification_settings ADD COLUMN ai_message_tone varchar(32)");
        runWithRetry("ALTER TABLE notification_settings ADD COLUMN payment_base_url varchar(255)");
        runWithRetry("ALTER TABLE notification_settings ADD COLUMN reminder_send_time varchar(16)");
        runWithRetry("ALTER TABLE notification_settings ADD COLUMN reminder_time_zone varchar(64)");
        runWithRetry("ALTER TABLE notification_settings ADD COLUMN include_overdue_invoices boolean");
        runWithRetry(
                "CREATE TABLE IF NOT EXISTS inbound_email_responses (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                        "message_id varchar(1000) UNIQUE," +
                        "references_header varchar(2000)," +
                        "invoice_id bigint," +
                        "customer_uid varchar(255)," +
                        "customer_name varchar(255)," +
                        "from_email varchar(255) NOT NULL," +
                        "subject varchar(500)," +
                        "body_preview varchar(2000)," +
                        "response_type varchar(32)," +
                        "status varchar(32)," +
                        "received_at datetime," +
                        "replied_at datetime," +
                        "updated_at datetime" +
                        ")"
        );
        runWithRetry("ALTER TABLE inbound_email_responses ADD COLUMN references_header varchar(2000)");
        runWithRetry("ALTER TABLE inbound_email_responses ADD COLUMN customer_uid varchar(255)");
        runWithRetry("CREATE INDEX IF NOT EXISTS idx_inbound_responses_received_at ON inbound_email_responses(received_at)");
    }

    private void ensureCustomerEmailMappingsTable() {
        runWithRetry(
                "CREATE TABLE IF NOT EXISTS customer_email_mappings (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                        "customer_uid varchar(255) UNIQUE NOT NULL," +
                        "email varchar(255) UNIQUE NOT NULL," +
                        "customer_name varchar(255)," +
                        "source_file_name varchar(255)," +
                        "updated_at datetime" +
                        ")"
        );
        runWithRetry("ALTER TABLE customer_email_mappings ADD COLUMN customer_uid varchar(255)");
        backfillCustomerUids();
        if (!customerMappingKeyIsRequired()) {
            runWithRetry("CREATE UNIQUE INDEX IF NOT EXISTS idx_customer_email_mappings_email ON customer_email_mappings(lower(email))");
            runWithRetry("CREATE UNIQUE INDEX IF NOT EXISTS idx_customer_email_mappings_uid ON customer_email_mappings(customer_uid)");
            return;
        }
        runWithRetry("ALTER TABLE customer_email_mappings RENAME TO customer_email_mappings_old_required_key");
        runWithRetry(
                "CREATE TABLE IF NOT EXISTS customer_email_mappings (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                        "customer_uid varchar(255) UNIQUE NOT NULL," +
                        "email varchar(255) UNIQUE NOT NULL," +
                        "customer_name varchar(255)," +
                        "source_file_name varchar(255)," +
                        "updated_at datetime" +
                        ")"
        );
        runWithRetry(
                "INSERT OR IGNORE INTO customer_email_mappings " +
                        "(id, customer_uid, email, customer_name, source_file_name, updated_at) " +
                        "SELECT id, COALESCE(customer_uid, 'cus_' || lower(hex(randomblob(16)))), email, customer_name, source_file_name, updated_at " +
                        "FROM customer_email_mappings_old_required_key"
        );
        runWithRetry("DROP TABLE customer_email_mappings_old_required_key");
        runWithRetry("CREATE UNIQUE INDEX IF NOT EXISTS idx_customer_email_mappings_email ON customer_email_mappings(lower(email))");
        runWithRetry("CREATE UNIQUE INDEX IF NOT EXISTS idx_customer_email_mappings_uid ON customer_email_mappings(customer_uid)");
    }

    private void backfillCustomerUids() {
        runWithRetry(
                "UPDATE customer_email_mappings " +
                        "SET customer_uid = 'cus_' || lower(hex(randomblob(16))) " +
                        "WHERE customer_uid IS NULL OR trim(customer_uid) = ''"
        );
    }

    private boolean customerMappingKeyIsRequired() {
        try {
            return jdbcTemplate.queryForList("PRAGMA table_info(customer_email_mappings)").stream()
                    .filter(row -> "mapping_key".equalsIgnoreCase(String.valueOf(row.get("name"))))
                    .map(row -> row.get("notnull"))
                    .map(this::isTruthySqliteFlag)
                    .findFirst()
                    .orElse(false);
        } catch (Exception ignored) {
            return false;
        }
    }

    private boolean isTruthySqliteFlag(Object value) {
        if (value instanceof Number number) {
            return number.intValue() != 0;
        }
        return "1".equals(String.valueOf(value));
    }

    private void runWithRetry(String sql) {
        for (int i = 0; i < 6; i++) {
            try {
                jdbcTemplate.execute(sql);
                return;
            } catch (Exception ignored) {
                if (i == 5) {
                    return;
                }
                try {
                    Thread.sleep(500L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }
}
