# Collectify Test Cases

These cases cover the current support email, invoice reminder buttons, and reminder flows. Backend logic is covered by JUnit tests; visual checks remain manual to keep the product lightweight.

## Automated JUnit Coverage

1. Valid invoice email request delegates to email sending.
2. Invalid invoice email address is rejected.
3. Marking an invoice paid stores paid status, paid time, and payment reference.
4. Marking a customer response stops future reminders by setting response time.
5. Manual-review invoice becomes ready after required fields are fixed.
6. Negative amount is rejected.
7. Invalid due date format is rejected.
8. Cashflow date window with from date after to date is rejected.
9. Invoice email preview builds invoice copy with payment link and sender name.
10. Reminder email preview supports friendly tone.
11. Unsupported preview type is rejected.
12. Inbox sync returns a clear result when no customers are configured.
13. Inbox sync rejects missing email account credentials.
14. Inbox sync rejects from date after to date.
15. Inbox sync rejects date ranges longer than 31 days.
16. Replying to a customer response rejects empty reply body.

## UI Checks

1. Support email is updated
   - Open Help / About.
   - Expected: contact email shows `appcollectify@gmail.com`.

2. Email settings wording is simple
   - Open Automation Settings.
   - Expected: sender name label says "Your name for email sign-off".
   - Expected: sender login label says "Email account used to send reminders".

3. Invoice action buttons have the same size
   - Open Invoice List.
   - Expected: Send Reminder and Stop Reminder have the same height and width.
   - Expected: buttons stay aligned when switching tabs and returning to Invoice List.

## Positive Scenarios

1. Send reminder for selected invoice
   - Select one unpaid invoice with a customer email.
   - Click Send Reminder.
   - Expected: reminder email is sent and success message shows sent count.

2. Stop reminder for selected unpaid invoice
   - Select one unpaid invoice.
   - Click Stop Reminder.
   - Expected: reminder is stopped and invoice status changes to stopped/customer responded.

3. Save automation settings
   - Enter sender name, sender email account, and reminder schedule.
   - Click Save.
   - Expected: settings save successfully and remain visible after reopening Automation Settings.

## Negative Scenarios

1. Send reminder with no invoice selected
   - Unselect all invoices.
   - Click Send Reminder.
   - Expected: app shows "Select at least one invoice."

2. Stop reminder with no invoice selected
   - Unselect all invoices.
   - Click Stop Reminder.
   - Expected: app shows "Select at least one invoice."

3. Stop reminders when paid invoices are selected
   - Select one unpaid invoice and one paid invoice.
   - Click Stop Reminder.
   - Expected: unpaid invoice is stopped and paid invoice is skipped.

4. Send reminder when customer email is missing
   - Select an invoice without a customer email.
   - Click Send Reminder.
   - Expected: invoice is skipped and skipped count is shown.

5. Save invalid sender email account
   - Enter a non-email value as the sender email account.
   - Try sending a reminder.
   - Expected: app/backend reports that sender email account must be a valid email address.

6. Sync customer responses with invalid date range
   - Open Customer Responses.
   - Set From date later than To date, or more than 31 days apart.
   - Click Sync Inbox.
   - Expected: app shows "Choose a valid response date range up to 31 days."
