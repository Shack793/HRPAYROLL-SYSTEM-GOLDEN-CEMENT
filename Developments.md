Golden Cement 3-in-1 System Training
====================================

This document contains two training aids:
1. A PowerPoint-ready cross-module Administrator training deck covering HR & Payroll,
   Finance & Billing, and Plant Operations.
2. The employee-dashboard session guide.

The three modules share one Keycloak sign-in realm, but keep their roles and
permissions separate. One named administrator can be granted a role in each
module and use the same sign-in to open the authorized workspaces. This is a
combination of explicit roles, not one universal administrator permission.
Administrators must not share credentials. Admin access does not automatically
allow posting money, changing physical measurements, or clocking for another
person.


Cross-module Administrator Training: Three Modules
==================================================

Audience and purpose
--------------------
Audience: the designated system administrator responsible for configuring
authorized access and supporting business owners across HR & Payroll, Finance &
Billing, and Plant Operations.

Suggested delivery: 90 minutes for presentation and demonstrations, followed by
a 30-minute supervised lab. Use a test environment, demo accounts, and synthetic
records. The real production values, passwords, tokens, employee data, bank
details, payroll, and customer financial information must not be shown.

Learning outcomes
-----------------
By the end, participants should be able to:
- Explain how one named account can use explicitly assigned roles across the
  shared sign-in while module permissions remain separate.
- Describe what HR Admin, Finance System Administrator, and Plant Operations
  Supervisor roles can and cannot do.
- Use the authorized account/role management path and test access with least
  privilege.
- Use the administrator's own employee attendance function where configured.
- Trace a safe test workflow in each module and recognize where to check its
  status or audit evidence.
- Triage a sign-in, permission, integration, or availability issue without
  bypassing controls or changing production records.

Can one admin work across all three modules?
--------------------------------------------
Yes: one person can have one named Keycloak identity with separate roles
provisioned for each workspace. SSO means one sign-in; each application still
checks its own role grants and keeps its own application session.

| Module/workspace | Role the administrator needs | Capabilities represented in this codebase | Important boundary |
|---|---|---|---|
| HR & Payroll | `hr_admin` (mapped to HR's Company/admin role) | HR users/roles and company configuration, employee administration, attendance, recruitment, and payroll administration under HR permissions. The role includes `clock-in-out`. | Clocking requires the same account to have its own Employee profile and an active assigned shift and attendance policy. Use My Attendance for the admin's own punches only. |
| Finance & Billing | `system_admin` | Finance view, staff management, settings, approval-policy and ledger administration, audit view, and supplier management. | The System Administrator role cannot post money. Finance transactions and approvals stay with their authorized Finance roles. `system_admin` is not automatically translated into HR Admin. |
| Plant Operations | `operations_supervisor` for oversight/approvals, plus only any additional Plant roles required for the person's approved duties | Operations overview, oversight, approved exception approvals, fleet approvals/tracking, and HSE/quality viewing as defined in the role matrix. | There is no single catch-all Plant Administrator role. This role does not grant every operational data-entry function, and an approver must not approve their own request. |

This is one administrator identity with multiple roles, not a shared "admin"
login and not an unrestricted superuser. If the person needs a Plant task beyond
the Operations Supervisor grants, assign the specific Plant role through the
approved access process. Keep Finance posting, operational entry, and approvals
separated wherever the workflow requires maker-checker or self-approval
protection.

Seeded demo administrator (local and 3-in-1 test deployments)
-------------------------------------------------------------
The shared test identity is `platformadmin` (`platformadmin@pms.local`). It is
for demonstrations and testing only; production deployments must create a
named administrator through the approved access process.

- Keycloak roles: `hr_admin`, `system_admin`, `operations_supervisor`,
  `employee`, plus the realm default role. HR maps `hr_admin` to the Company
  admin role and adds `employee`; Finance and Plant use their own role checks.
- HR local setup: `PlatformAdminSeeder` creates the matching HR user, assigns
  its roles, creates its own Employee profile, and assigns active default
  shift and attendance policy (creating Morning Shift and Standard Attendance
  Policy when no active defaults exist).
- Fresh Keycloak realms get the identity from `infra/keycloak/realm-pms.json`;
  the 3-in-1 realm builder gives it the shared `TEST_USER_PASSWORD`. For an
  existing realm run `PLATFORM_ADMIN_PASSWORD='...' node
  scripts/seed-platform-admin.mjs` (set `KEYCLOAK_URL` and admin credentials
  for a remote realm). It is idempotent, adds missing roles, and does not
  reset the password unless `PLATFORM_ADMIN_RESET_PASSWORD=true` is set.
- Seed or repair the HR account with `php artisan db:seed
  --class=PlatformAdminSeeder --force` from `apps/hr`. Running it repeatedly
  does not duplicate the user or Employee profile. The 3-in-1 HR entrypoint
  also runs it when `IS_DEMO=true`, and `scripts/gc3.sh seed-admin` runs both
  seeders against the live gc3 stack. `scripts/gc3.sh release` also
  idempotently runs the Keycloak seeder after switching releases.
- On SSO, the first sign-in links to the existing HR user by verified email;
  later sign-ins keep its role mappings synchronized. Its own attendance still
  requires a configured working day, active shift and policy, no blocking
  approved leave, and successful face/webcam or device-biometric verification
  from an allowed network where configured.
- The production realm generator excludes all demo users, and the automatic HR
  seeder only runs in demo mode. The seeded administrator still cannot post
  money, change measurements, or clock another person.

PowerPoint slide plan and presenter notes
-----------------------------------------

### Slide 1 — Title and administrator objectives (3 minutes)

**On the slide**
- Golden Cement 3-in-1: Cross-module Administrator Enablement
- HR & Payroll | Finance & Billing | Plant Operations
- Environment, date, presenter, and support contact

**Say:** "Today we will work through what the designated administrator can
configure and see in each module, what remains with specialist business roles,
and how the same administrator records their own attendance."

**Teach/demo:** State whether the session uses test or production. Confirm all
participants know the support and business-owner contacts.

### Slide 2 — The three modules and shared sign-in (5 minutes)

**On the slide**
- HR & Payroll: workforce records, attendance, leave, recruitment, performance,
  and payroll.
- Finance & Billing: sales-to-cash, billing, receivables, payables, accounting,
  and financial reporting.
- Plant Operations: weighbridge, gate, loading, warehouse, production, fleet,
  and related dispatch workflows.
- One named identity can hold multiple explicitly assigned roles.
- Each application enforces its own role grants; sign-in is shared, permissions
  are not.

**Say:** "The same administrator can open each authorized workspace without
separate passwords. That does not make the account all-powerful: HR, Finance,
and Plant check different roles."

**Teach/demo:** Sign in with a prepared multi-role demo identity. Open HR &
Payroll and Finance & Billing/Plant Operations from the available workspace
links. Point out that each workspace has its own menus and permissions.

### Slide 3 — Administrator role combination and boundaries (7 minutes)

**On the slide**
- HR: `hr_admin` / HR Company-admin role.
- Finance: `system_admin`.
- Plant: `operations_supervisor` plus only approved task-specific roles.
- These are separate role grants attached to one named account.

**Say:** "There is no single universal Admin role in this system. We create one
administrator identity and grant the necessary role in each module. We do not
give every operational permission just because someone is an administrator."

**Teach/demo:** Show a role matrix. Ask what happens if the admin needs to edit
an employee record, post a customer receipt, or correct a scale ticket. Expected:
HR role/process, authorized Finance role, and Plant procedure respectively.

### Slide 4 — Provision one administrator identity (8 minutes)

**On the slide**
- One named Keycloak identity; no shared admin passwords.
- Assign `hr_admin`, `system_admin`, and an approved Plant role separately.
- Verify roles in each module; do not infer permissions from the sign-in.
- Review access on role changes and disable departed accounts promptly.
- Do not share passwords, MFA codes, tokens, or service credentials.

**Say:** "Add only the roles needed for the administrator's approved duties.
Adding a role in one module does not automatically add it in another."

**Teach/demo:** In test, show the approved user-role management path, assign
each role separately, and verify the resulting module links. Do not expose
credentials. Verify that a role absent from the account does not appear. On a
3-in-1 test deployment, the prepared `platformadmin` identity and its HR
Employee profile can be used instead of creating the demo account live.

### Slide 5 — HR & Payroll: HR Administrator capabilities (7 minutes)

**On the slide**
- HR Admin controls HR system users, roles, and designated company settings.
- HR Officers handle daily employee and HR workflows.
- Employees use their own self-service pages.
- Payroll and employee records are sensitive; restrict access and protect
  exports.

**Say:** "The HR Admin role administers the HR workspace, including employee and
payroll setup. Use payroll access only for authorized work, and preserve the
approval and audit steps."

**Teach/demo:** Use a test HR Admin, HR Officer, and Employee account. Verify
that each sees the expected menus and that an Employee cannot open an
administrative page by entering its URL directly. Demonstrate where HR Admin
manages HR users/roles, without changing production roles or employee records.
For the administrator's own attendance, open **My Attendance**, verify using
the configured face or device-biometric method, and clock in/out. The account
needs `clock-in-out`, its own Employee profile, and an active assigned shift and
attendance policy. In test, `platformadmin` is seeded with these; SSO profile
provisioning assigns active defaults when available. Clock-in also requires a
configured working day, no blocking approved leave, and successful face/webcam
verification from an allowed work-area network (or a registered device
biometric as configured). The admin role does not allow clocking for another
person.

### Slide 6 — HR & Payroll: support scenarios (5 minutes)

**On the slide**
- Can't sign in: check account state, SSO availability, MFA, and time/context of
  the error; escalate identity issues through the approved route.
- Missing menu: confirm role and permission before changing access.
- Attendance or payroll discrepancy: preserve evidence and refer to HR/payroll
  owner; IT must not silently edit the business record.
- Protect sensitive exports, screenshots, and employee data.

**Say:** "Capture the error and the account/module involved, but do not ask for
or record a password, MFA code, or unnecessary personal information."

**Teach/demo:** Walk through a fictional ticket: user can sign in but lacks an
authorized menu. Have trainees identify whether the next step is a permission
check, an HR decision, or an infrastructure escalation.

### Slide 7 — Finance & Billing: System Administrator capabilities (7 minutes)

**On the slide**
- Finance system administration includes technical/system settings, staff
  access, and designated configuration.
- Finance roles separate cashier, finance officer, approver, auditor, sales,
  operations, and customer access.
- Maker-checker approval, ledger controls, and audit trail are business
  safeguards, not obstacles to bypass.

**Say:** "The Finance System Administrator manages system settings, staff, and
  approval policies, and can inspect finance and audit information. This role
  cannot post money; Finance transaction roles and approvals remain separate."

**Teach/demo:** With a test `system_admin`, show staff and settings
administration, approval-policy/ledger administration, and the audit view.
Use a synthetic invoice or payment notice for status tracking. Demonstrate that
this role cannot post a receipt or other money-moving transaction; those remain
with authorized Finance roles.

### Slide 8 — Finance & Billing: controls and support triage (5 minutes)

**On the slide**
- A payment notice is not a verified receipt.
- Billing and financial changes follow approval and audit controls.
- Repeated integration requests must be safe to retry; integrations use
  idempotency controls.
- For an unexplained difference, preserve transaction references and escalate
  to Finance.

**Say:** "Do not fix a mismatch by creating a second transaction. First identify
  its reference and status, then let the authorized Finance user decide the
  correction."

**Teach/demo:** Trace a synthetic delivery/payment from its visible status to an
  audit entry. Discuss what evidence belongs in a support ticket and what must
  remain confidential.

### Slide 9 — Plant Operations: Operations Supervisor capabilities (7 minutes)

**On the slide**
- Operational areas include weighbridge tickets, gate checks, loading, fleet,
  warehouse, and production.
- Physical measurements and operational corrections require authorized Plant
  procedures.
- A scale/site gateway may send tickets through an integration; connectivity
  and heartbeat are technical signals, not proof that a delivery is correct.
- Manual-entry workflows are controlled fallbacks and may require review.

**Say:** "The Operations Supervisor role provides oversight and approves
  specified exceptions; it is not every Plant operator role. The physical
  operation and measurements must follow Plant procedures."

**Teach/demo:** Show an operations overview and a synthetic held/exception
ticket. Demonstrate what an Operations Supervisor may review or approve, and
where weighbridge, gate, warehouse, or production entry requires its own Plant
role. Never alter physical weights to make a demo pass.

### Slide 10 — Cross-module integrations and service health (6 minutes)

**On the slide**
- Know which system sends and receives each integration message.
- Check service health, timestamps, references, and error status using approved
  monitoring and logs.
- Retry only using the documented safe procedure; do not replay arbitrary
  writes.
- Keep secrets in the approved secret store; rotate and restrict access.
- Escalate contract, mapping, or data-quality issues to the owning technical and
  business teams.

**Say:** "A green service check does not guarantee that a business event was
  accepted. Confirm the event reference and resulting status in the receiving
  module."

**Teach/demo:** Trace a synthetic weighbridge/delivery event to its Finance
  status using the documented reference. Explain the administrator's
  configuration/monitoring role and who owns the business decision at each step.

### Slide 11 — Audit, privacy, and safe evidence (5 minutes)

**On the slide**
- Use named accounts; audit trails make actions attributable.
- Access only records needed to resolve the issue.
- Do not export, email, or screenshot payroll, bank, identity, or customer data
  unless the approved procedure requires it.
- Include timestamps, module, non-sensitive record reference, and error text in
  tickets; redact secrets and unnecessary personal data.

**Say:** "Logs are for accountable troubleshooting, not browsing. Follow
  retention and access rules, and escalate suspected exposure immediately."

**Teach/demo:** Give trainees a fictional log excerpt and ask them to redact a
  token and personal data before attaching it to a support ticket.

### Slide 12 — Administrator change, backup, and recovery responsibilities (5 minutes)

**On the slide**
- Use the organization's approved change window, backup, restore, and rollback
  runbooks.
- Confirm scope, owner, impact, and rollback before a change.
- Never experiment with migrations, resets, realm imports, or production
  restarts during a user-facing training or live business operation.
- Verify recovery and notify business owners after a service restoration.

**Say:** "This session teaches the control points; use the approved deployment
runbook for actual backup or recovery. A backup is not proven until restoration
has been tested."

**Teach/demo:** Walk through a tabletop change request and identify the
pre-check, approval, communication, rollback, and post-check. Do not perform
destructive operations as a classroom exercise.

### Slide 13 — Incident triage and escalation (5 minutes)

**On the slide**
1. Identify module, environment, users affected, start time, and business impact.
2. Check service/SSO health and whether the issue is access, integration, or
   business data.
3. Preserve safe evidence and reference IDs.
4. Avoid duplicate writes and manual data edits.
5. Escalate to the module owner and technical on-call; communicate status.

**Say:** "Restore service safely, but do not bypass approval, access control, or
data integrity to make a screen appear successful."

**Teach/demo:** In groups, classify one fictional scenario from each module and
  name the first IT check, the business owner, and the escalation evidence.

### Slide 14 — Supervised cross-module administrator lab (20-30 minutes)

**Lab stations**
- **HR & Payroll:** use the admin role to locate employee/HR administration.
  Then open My Attendance with `platformadmin` on the 3-in-1 test deployment
  (or a dedicated test identity), verify, and record a test clock-in/out. The
  seeded identity has its own Employee profile, Morning Shift, and Standard
  Attendance Policy; confirm working days and face/passkey verification before
  the lab.
- **Finance & Billing:** use `system_admin` to inspect staff/settings and a
  synthetic invoice/audit entry. Confirm that the role cannot post a receipt.
- **Plant Operations:** use `operations_supervisor` to inspect oversight and
  an exception. Identify which task-specific role is needed for an operational
  entry; do not alter a measurement.
- **Cross-module:** use one named account to move between all authorized
  workspaces and verify each module's role-specific limits.

**Success criteria:** Each trainee can name the role used in each module, show
the admin's own attendance flow, identify a denied action that belongs to a
business role, and explain what evidence to capture.

### Slide 15 — Knowledge check and close (5 minutes)

Ask participants:
1. Can one person use a single sign-in across all three modules?
   **Expected:** Yes, when explicitly assigned the needed HR, Finance, and Plant
   roles; these remain separate grants, not one universal admin role.
2. Who corrects an attendance or payroll record?
   **Expected:** The authorized HR/payroll owner through the approved process.
3. Who verifies a payment or approves a financial correction?
   **Expected:** The authorized Finance role, with required approvals.
4. Who decides whether a weighbridge measurement should be corrected?
   **Expected:** The authorized Plant/operations owner under its procedure.
5. What should the administrator do before retrying an integration write?
   **Expected:** Check reference and status, then follow documented idempotent
   retry procedure.
6. Can an HR Admin clock in?
   **Expected:** Yes, for themself, when their account has clock-in permission,
   an employee profile, an active assigned shift and attendance policy, a
   configured working day, no blocking approved leave, and successful
   face/webcam or device-biometric verification as configured. The 3-in-1
   `platformadmin` seed prepares the profile and HR defaults, but real clock-in
   still enforces verification and working-day checks.

**Close:** Share the support channel, escalation contacts, and runbook location.
Ask trainees to report access issues through the approved ticket process.

Administrator preparation checklist
-----------------------------------
- Confirm which deployment and environment will be shown; never use production
  data for the training demo.
- Prepare a named test identity with `hr_admin`, `system_admin`, and an
  approved Plant role. Also prepare separate HR Officer, Employee, Finance
  Officer/Cashier, Auditor, and Plant operator accounts to demonstrate role
  boundaries.
- For the admin clock-in exercise, confirm its HR profile has an Employee row,
  active assigned shift, active attendance policy, and allowed verification
  method. The seeder and SSO profile provisioning assign active defaults when
  available, but confirm the assignments are active; the seeded `platformadmin`
  identity is prepared automatically on the 3-in-1 test deployment.
- Confirm `platformadmin` exists in Keycloak (run `scripts/seed-platform-admin.mjs`
  for an existing realm) and in HR (run `PlatformAdminSeeder`); both are
  idempotent and preserve an existing password unless explicitly reset.
- Confirm working days are configured and the demo day is a working day with
  no approved leave before demonstrating clock-in.
- Verify role grants and module routes before the session.
- Prepare synthetic attendance, invoice/payment, and weighbridge examples.
- Confirm SSO, module health pages, and safe monitoring views are available.
- Have current escalation contacts, access request process, integration
  documentation, and change/recovery runbooks ready.
- Do not display passwords, MFA secrets, tokens, bank data, real payroll, or
  personal employee records.

Module ownership reminder
-------------------------
Administrator access does not remove module-specific business controls:
- HR owns workforce data, attendance decisions, leave, and payroll processing.
- Finance owns billing, receipts, ledger, financial approval rules, and close.
- Plant Operations owns physical weighing, loading, inventory, and production
  decisions.
- The cross-module administrator uses only the capabilities of assigned roles;
  specialist business actions remain restricted and audited.


Employee Dashboard Training Session
===================================

Purpose
-------
This separate employee session focuses on employee self-service, not the full
HR and Payroll workflow. Use designated demo accounts and synthetic data; do
not display real personal, salary, bank, tax, or login information.

Learning outcomes
-----------------
Employees should be able to sign in, understand their attendance state, use the
configured clock-in/out method, find announcements and meetings, and know where
to get help.

Small HR/Admin setup before the session
---------------------------------------
- Select an active demo employee account and test sign-in.
- If an administrator will demonstrate clocking, the seeded `platformadmin`
  identity on the 3-in-1 test deployment already has an Employee profile,
  shift, policy, and `clock-in-out`. Otherwise link that same account to an
  employee profile and assign its shift and attendance policy; it must have the
  `clock-in-out` permission.
- Confirm the employee has an active shift and attendance policy and that
  working days are configured.
- For face verification, check camera access, enrollment, and network mode. For
  device biometrics, register a passkey on the demo device.
- Add a harmless demo announcement/meeting if the dashboard is empty.
- Have an HR account ready to confirm the demo attendance record.
- Do not configure salaries, run payroll, or change live employee attendance.

Dashboard cards: purpose, presenter words, and exercise
-------------------------------------------------------

| Area | Purpose | What to say | Exercise |
|---|---|---|---|
| Greeting and shift summary | Shows the signed-in employee, attendance state, and assigned shift summary. | "This is your personal dashboard. Check that you are signed in as yourself. Contact HR privately if your shift looks wrong." | Find the name, attendance state, and shift; do not change the shift. |
| Attendance | Records today's clock-in/out after face or device-biometric verification and shows the resulting times/status. | "Clock In starts today's attendance record; Clock Out completes the same record. Clock Out is available after the dashboard recognizes an active clock-in." | On demo accounts only, clock in, confirm the time/status, then clock out. HR checks the matching date row in Attendance Records. |
| Total Awards | Counts recognitions associated with the employee. | "This is a summary of recognitions HR recorded for you." | Find the card. Do not compare or disclose values in the group. |
| Total Warnings | Counts warnings associated with the employee. | "This is a private summary. Discuss questions with HR privately." | Locate the card without announcing its value. |
| Total Complaints | Counts complaints associated with the employee. | "This is sensitive; use the appropriate private HR channel if you have a question." | Locate the card without disclosing details or count. |
| Recent Announcements | Shows recent company announcement headlines, categories, dates, and urgent markers. | "Check here for recent updates and urgent notices." | Find the newest headline, date/category, and urgent marker if present. |
| Upcoming Meetings | Shows future meetings with date/time and status. | "Use this list to check when a meeting is scheduled and its status." | Find the next demo meeting; if none is listed, skip the exercise. |

Employee self-service navigation (not necessarily dashboard cards)
-----------------------------------------------------------------
- **Calendar:** find a supplied training event and return to the dashboard.
- **My Profile:** identify where personal profile details are displayed; ask HR
  to correct official information.
- **My Performance:** view own goals/reviews read-only. HR or the authorized
  manager updates goal progress; employees do not edit progress here.
- **My Tickets / My Visitors, if enabled:** find only the employee's own item;
  never display another person's record.

Attendance practical and key points
-----------------------------------
- On a demo account, start with "Not clocked in yet," use the configured
  verification method, and confirm the clock-in time and active status.
- Clock out, verify, and confirm the displayed clock-out time and completed
  status. HR checks the same employee/date row in Attendance Records.
- Clock Out is unavailable until an active clock-in is recognized. The shift end
  time does not itself prevent an earlier clock-out.
- A non-working day, approved leave, missing shift/policy, or invalid
  verification can prevent attendance recording.
- Attendance records actual punches; timesheets are separate work-hour
  descriptions/reports.
- Never test with an employee's live account. If verification fails, use a
  labeled synthetic example rather than changing a real record.


Existing questions and follow-up items
=======================================

The following questions and requests are retained as follow-up items. Their
presence here does not mean they have been answered, configured, or implemented.

HR product questions
--------------------
- Explain in the code the difference between Employee ID and Employee Code.
- Recruitment:
  - Explain Candidate Onboarding and the onboarding checklist; clarify how
    onboarding differs from orientation.
  - Explain Assessment Type and Assessment Name, and whether configurable
    assessment types/names can be added for use in forms.
  - Explain how Offers work and who can see them.
  - Explain the difference between Locations and Branches.
- Explain where Warning Types, Termination Types, and Complaint Types are added
  or configured.
- Explain where Salary Component Type and Calculation Type are configured.

Implementation requests (not completed by this document)
--------------------------------------------------------
- Add employee bank details.
- Add Payroll Reversal so an authorized reversal returns a pay run and generated
  slips to Draft, subject to safe accounting/audit controls.
- Confirm whether HR Admin can see all tick logs; if not, grant appropriate
  visibility to all logs.
- Confirm My Tickets visibility for employees; make it available to every
  employee except HR Admin if required.
- Keep anonymous ticket submission disabled for now.
- Add a My Visitors side menu for every employee, scoped to only that employee's
  visitor records.
- HR Officer and HR Admin should see all visitor records.
- Keep Visitor Log distinct from My Visitors.
- Limit Visitor Log to HR Admin, HR Officer, and Reception roles.