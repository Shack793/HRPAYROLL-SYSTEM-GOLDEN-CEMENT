# HR & Payroll: From Employee Record to Trusted Pay
.[]
## Purpose

Use this guide to present the HR and Payroll capabilities as one connected employee
journey. The central message is:

> **One governed employee record. One accountable HR workflow. One clear path from
> attendance to payroll and payslip.**

Recommended format: **17–20 minutes**, followed by questions. Use a demo or training
environment with synthetic data; do not project real employee salary or personal data.

## What the system is designed to solve

| Business challenge | HR workflow | Payroll value |
|---|---|---|
| Employee information and follow-up are scattered | Keep employee records and HR activity in one workspace | Payroll starts from the employee and salary records maintained by HR |
| Attendance and leave details arrive late or need correction | Record attendance, review regularizations, and track leave applications and balances | Recorded attendance and approved leave feed the payroll calculation |
| Payroll preparation requires repeated checking | Maintain salary structures and earning/deduction components; prepare a dated payroll run | Review run totals and employee entries, then generate payslips |
| Employees repeatedly ask HR for basic updates | Give employees a self-service dashboard and role-appropriate pages | Let employees retrieve their own payslips rather than browse payroll administration |
| Too many people can see or change sensitive information | Separate administrator, HR officer, and employee responsibilities | Restrict salary and payroll administration to authorized HR roles |

These are workflow capabilities, not a promise of a particular time or cost saving.
Use measured pilot results before quoting savings or accuracy improvements.

## The three roles

| Role | Presentation message | Show in the demo | Keep out of scope |
|---|---|---|---|
| **HR Admin** | “I govern the system and make sure access matches responsibility.” | System Control, users/roles, company configuration, and an overview of HR and Payroll | Do not imply that every configuration choice is already correct in GC3 |
| **HR Officer** | “I run the people operation and prepare payroll from reviewed HR inputs.” | Employee records, attendance, leave, performance/training as relevant, salary setup, payroll runs, and payslip generation | Do not use the HR Officer account to show system-wide role administration |
| **Employee** | “I can handle my own HR tasks and find my own information.” | Personal dashboard, attendance/clock-in options, own leave and attendance workflows, assigned training, and own payslips | Do not show salary administration, other employees’ records, or HR configuration |

**Intended local role mapping:** `hr_admin` → company, `hr_officer` → HR, and
`employee` → employee. Confirm the effective role and landing dashboard on the
environment used for the presentation rather than relying on the username alone.

## Slide-by-slide presentation

### 1. Opening: the human cost of disconnected processes — 1 minute

**Say:** “A payroll question is often not just a payroll question. It can start weeks
earlier—with an employee record, an attendance exception, or a leave decision that
was difficult to find. Today I’ll show how HR and Payroll connect that journey.”

**Show:** Title slide with the employee journey:
`Employee → Attendance and Leave → HR Review → Payroll Run → Payslip`.

### 2. The outcome: one connected HR and Payroll workflow — 1.5 minutes

**Say:** “The value is not a long list of screens. It is that the people process and
the pay process can use the same employee context, with different access for each
role.”

**Show:** A simple diagram, not a live data table. Explain that HR maintains the
records and payroll inputs; employees see only the self-service experience intended
for their role.

### 3. Employee view: self-service without system complexity — 2 minutes

**Show:** Sign in as the Employee demo account and open **Overview → Dashboard**.
Point out the personal overview, attendance area, announcements, and upcoming
meetings if populated.

Then show the relevant self-service paths:

- **Workforce Management → Attendance:** personal attendance/regularization views.
- **Leave Management:** own applications and balance.
- **Finance & Assets → Payroll Management → Payslips:** own payslips.
- **Training & Development / Performance Management:** assigned training and own
  goals or reviews, when enabled for the account.

**Say:** “The employee is not expected to understand payroll administration. They
need a clear place to complete their own tasks and find their own information.”

**Do not:** Open **Employee Salaries** or show salary amounts. Confirm before the
presentation that the Employee role cannot open payroll administration routes, even
by entering a URL directly.

### 4. HR Officer view: turn activity into an HR process — 2 minutes

**Show:** Sign in as HR Officer. Open a prepared, synthetic employee record, then
show one attendance exception or leave application and how HR reviews its status.
If the demo dataset is populated, briefly show one relevant training or performance
item.

**Say:** “The HR Officer is the operational owner: keeping employee information
usable, resolving exceptions, and preparing the data Payroll depends on.”

**Keep it focused:** Choose one example each for employee information, attendance,
and leave. Avoid touring every submenu.

### 5. HR Admin view: govern access and accountability — 1.5 minutes

**Show:** Sign in as HR Admin and open the **System Control** area. Show the role or
user configuration at a high level, without editing it during the presentation.

**Say:** “Administration is separate from daily HR operations. The HR Admin is
responsible for governance; the HR Officer handles day-to-day execution; employees
handle their own self-service tasks.”

**Do not:** Display passwords, secrets, or personal account details.

### 6. Payroll preparation: explain the inputs — 1.5 minutes

**Show:** As HR Officer, point to the prepared salary structure/components and the
payroll period. Do not edit real salary data on a live environment.

**Say:** “The run needs configured working days, employee salary records, attendance,
approved leave, and the applicable earning and deduction components. This is why
good HR data matters before payroll starts.”

The current implementation uses attendance status, overtime, approved paid/unpaid
leave, salary components, and configured working days in its payroll calculation.
Confirm the organization’s payroll policy and component setup before describing any
specific calculation as final.

### 7. Payroll run: review before processing — 2 minutes

**Show:** Open **Finance & Assets → Payroll Management → Payroll Runs**. Use a
pre-created **draft** run for a demo period. Show the pay period, status, and
employee-level entries/totals using synthetic data.

**Say:** “A payroll run makes the period and its results reviewable. The HR Officer
can inspect the prepared figures before processing and generating payslips.”

**Do not:** Process payroll on production or a live company database as a
presentation shortcut. Run that step only in an isolated demo environment after
checking the inputs.

### 8. Close the loop: employee receives a payslip — 1 minute

**Show:** Return to the Employee demo account and open **Payslips**. Use a synthetic
record and show where the employee can view or download it.

**Say:** “The journey ends where the employee needs it to: their own pay information,
without giving them access to payroll administration.”

### 9. Trust: role boundaries are part of the product — 1 minute

**Show:** A simple role matrix rather than personal data:

- HR Admin: system governance.
- HR Officer: HR and Payroll operations.
- Employee: own self-service.

**Say:** “A usable system is not only about what each person can do. It is also about
what they should not be able to see or change.”

### 10. Proving value with real measures — 1.5 minutes

Use actual baseline and pilot figures only. Suggested measures:

| Measure | Baseline | Pilot result |
|---|---:|---:|
| Time to prepare and review a payroll run | `[measure first]` | `[fill from pilot]` |
| Payroll corrections per period | `[measure first]` | `[fill from pilot]` |
| Attendance exceptions unresolved at payroll cutoff | `[measure first]` | `[fill from pilot]` |
| Average leave decision time | `[measure first]` | `[fill from pilot]` |
| Employees who retrieve their own payslip | `[measure first]` | `[fill from pilot]` |

**Say:** “We will call the improvement when the pilot data proves it. The system
gives us a workflow we can measure; we should not invent a savings percentage.”

### 11. Close with the value — 1 minute

**Say:** “One employee journey, from HR record to attendance, leave, payroll, and
payslip. Clear responsibility for HR Admin, HR Officer, and Employee. Less chasing
for information—and a more transparent process for the people who depend on it.
That is how HR service earns confidence in every payslip.”

**Ask for:** Agreement on the pilot group, the payroll period to test, and the
baseline measures to collect.

## Suggested live-demo sequence

1. Start with the Employee account and show the personal dashboard.
2. Show one prepared attendance/leave example; do not create real records during
   the meeting.
3. Switch to HR Officer and review the same synthetic employee context.
4. Open a draft Payroll Run; explain the input checks and show totals without
   processing a live run.
5. Switch back to Employee and show that the employee experience is the payslip,
   not salary administration.
6. Finish as HR Admin with role governance and the access boundary.

Use separate demo accounts and sign out between roles. Do not merely describe a
permission boundary—test it with the actual Employee account and, if possible, test
the protected route directly.

## Presenter pre-flight checklist

- **Resolve the GC3 role mismatch first.** GC3 previously showed HR Admin and HR
  Officer on an Employee-style personal dashboard. Confirm each account’s role,
  dashboard, and sidebar before using GC3 on a projector.
- **Verify Employee restrictions on the target environment.** The local permission
  changes remove Employee Salaries, HR Documents, Employee Contracts, and Career
  from the Employee role. Those changes are not live until deployed and the
  effective role permissions are updated and rechecked.
- Test Employee access to protected pages directly, not just sidebar visibility.
- Use synthetic employee and payroll data; hide browser password managers and avoid
  showing credentials.
- Confirm working days, salary records, earning/deduction components, attendance,
  and approved leave in the demo dataset.
- Use a draft run. Never process a real payroll as a stage demonstration.
- Test clock-in/biometric/browser permissions if those are part of the demo; have a
  screenshot or alternate explanation ready.
- Do not claim statutory compliance, bank payment, tax filing, or a specific
  savings percentage unless those capabilities and results have been verified.
- Do not push to `main` as a presentation-preparation step: a successful CI run on
  `main` can trigger the GC3 deployment workflow.

## Presenter reference

- Role and employee-permission definitions: `../apps/hr/app/Models/User.php`
- Shared identity-to-HR role mapping: `../apps/hr/app/Services/HrAccountSync.php`
- HR/Payroll navigation labels: `../apps/hr/resources/js/components/app-sidebar.tsx`
- Payroll calculation inputs and run processing: `../apps/hr/app/Models/PayrollRun.php`
- Payroll run interface data: `../apps/hr/app/Http/Controllers/PayrollRunController.php`
