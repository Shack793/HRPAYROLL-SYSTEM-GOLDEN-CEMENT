# HR System Walkthrough: HR Officer, Employee, HR Admin

Brief presenter guide. Three demo accounts: `hrofficer`, `employee`, `hradmin`.

Role mapping: `hr_officer` -> HR role, `employee` -> employee role, `hr_admin` -> company (admin) role.

---

## 1. HR Officer (hrofficer) - runs the people operation

**Message:** "I keep employee data correct, resolve attendance and leave exceptions, and prepare the inputs payroll depends on."

### Step-by-step flow

| Step | Module | What it does / problem it solves |
|---|---|---|
| 1 | **Organization Structure** (Branches, Departments, Designations, Holidays, Announcements) | Sets up the company once so every employee, report, and payroll record uses the same structure. |
| 2 | **Employees** | One record per worker (job, branch, department, designation, shift, status). Stops employee information being scattered across files. |
| 3 | **Attendance** (Attendance Records, Timesheet, Biometric Attendance, Regularizations, Shifts, Policies) | Captures daily time, shows exceptions, and lets HR correct mistakes. Solves late, missing, or wrong attendance before payday. |
| 4 | **Leave Management** (Applications, Balances, Types, Policies) | Employees apply; HR approves or rejects and balances stay correct. Solves untracked leave and wrong leave balances. |
| 5 | **Recruitment** (Job Postings, Candidates, Interviews, Offers, Onboarding, Assessments) | Moves a hire from vacancy to accepted offer to onboarding in one pipeline. Solves lost CVs and unclear hiring stages. |
| 6 | **Employee Lifecycle** (Awards, Promotions, Transfers, Warnings, Resignations, Terminations, Trips, Complaints) | Records career and conduct events with dates. Solves HR history that no one can find later. |
| 7 | **Performance Management** (Reviews, Goals, Review Cycles, Indicators) | Sets goals and records appraisals. Solves performance decisions made without evidence. |
| 8 | **Training & Development** (Programs, Sessions, Employee Trainings, Assessments) | Assigns and tracks training. Solves skills and compliance training being forgotten. |
| 9 | **Payroll Management** (Salary Components, Employee Salaries, Payroll Runs, Payslips) | Builds salary, prepares a dated payroll run, reviews entries, then generates payslips. Solves manual payroll and calculation errors. |
| 10 | **Documents & Contracts** (HR Documents, Employee Contracts, Acknowledgments, Templates) | Generates and stores contracts and HR documents. Solves paperwork, missing signatures, and version confusion. |
| 11 | **Asset Management** (Assets, Depreciation, Asset Types) | Assigns company assets and tracks value. Solves lost or unassigned equipment. |
| 12 | **Meetings** (Meetings, Action Items, Rooms, Types) | Schedules meetings and tracks follow-up actions. Solves decisions and tasks being forgotten. |
| 13 | **Calendar** and **Media Library** | Shared events and stored files/images. |

### Suggested demo path (5-7 minutes)
1. Open **Employees** and show one employee record.
2. Open **Attendance** and resolve one regularization.
3. Open **Leave Applications** and approve/reject one request.
4. Open **Payroll Runs** and show a draft run and its entries.
5. Open **Payslips** and show generation/download.

**Do not:** use the HR Officer account to change Users, Roles, or company Settings. Those belong to HR Admin.

---

## 2. Employee Dashboard - self-service

**Message:** "I can handle my own attendance and see my own information without touching HR administration."

### Clock In / Clock Out

1. Sign in as `employee`. The system opens the **Dashboard**.
2. In the **Attendance** card, choose a verification method:
   - **Webcam face** - register your face the first time, then verify with the camera.
   - **Device biometric** - register a passkey (Windows Hello / Touch ID), then verify with the device.
3. Click **Clock In** and complete the verification. The card shows the clock-in time and "Currently clocked in".
4. At the end of the shift, click **Clock Out** and verify again. The card shows the clock-out time and "Clocked out".
5. The **Clock In** button is disabled while clocked in; **Clock Out** is disabled until you clock in.

System rules enforced on clock in/out:
- Must be a configured working day.
- Cannot clock in while on approved leave.
- Cannot clock in twice for the same day.
- Face clock-in requires the allowed work-area network.

### Employee dashboard modules

| Module | What the employee can do |
|---|---|
| **Attendance** | Clock in/out, see today's clock-in and clock-out times and current status. |
| **Awards** | See the count of recognitions received. |
| **Warnings** | See the count of warnings issued to them. |
| **Complaints** | See the count of complaints filed against them. |
| **Recent Announcements** | Read the latest company announcements, including urgent ones. |
| **Upcoming Meetings** | See scheduled meetings, dates, times, and status. |
| **Calendar** | View shared calendar events. |
| **Profile / sign-out** | Manage own account session. |

**Employee cannot:** open the employee list, salaries, payroll runs, HR documents/contracts, users, roles, or settings. This is the security boundary to demonstrate.

---

## 3. HR Admin (hradmin) - governs the system

**Message:** "I control access and company configuration; the HR Officer runs daily HR work."

HR Admin has all HR Officer modules plus the **System Control** area.

### System Control modules

| Module | What it is for |
|---|---|
| **Users** | Create, disable, and manage staff accounts and which role each person holds. |
| **Roles** | Define what each role is allowed to see and do (permission control). |
| **Currency** | Set the currency used across money fields. |
| **Settings** | Company-wide setup: working days, branding, attendance rules, and other system options. |
| **Landing Page** | Manage the public landing page and custom pages (non-SaaS setup). |

### HR Admin responsibilities
- Decide **who gets which role** (HR Admin, HR Officer, Employee).
- Configure the company once so HR Officer and employees work from correct rules.
- Review the full HR and Payroll picture without doing every daily transaction.
- Keep sensitive access limited: salary and payroll administration stay with authorized roles.

**Do not:** display passwords, secrets, or personal account details during the presentation.

---

## Quick role comparison

| Area | HR Admin | HR Officer | Employee |
|---|---|---|---|
| Dashboard | Company dashboard | Company dashboard | Personal dashboard |
| Employees | Full | Full | Own record only |
| Attendance | Full | Full | Clock in/out only |
| Leave | Full | Full | Own (when exposed) |
| Payroll | Full | Full | No |
| Recruitment / Performance / Training | Full | Full | Own items only |
| Users / Roles / Settings | Yes | No | No |

**Presenter note:** sign out between roles. Test the employee boundary by trying to open an admin page directly, not just by looking at the sidebar.
