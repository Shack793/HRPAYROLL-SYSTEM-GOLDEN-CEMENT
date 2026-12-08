# Security incident runbook

For whoever is on call for the Golden Cement Ghana Ltd. finance system. Keep it next to the on-call phone; review it twice a
year with a rehearsal (a restore drill and one tabletop scenario below).

## Who

| Role | Name | Phone |
|---|---|---|
| Incident lead (system administrator on call) | _fill in_ | _fill in_ |
| Finance manager (business owner) | _fill in_ | _fill in_ |
| Data protection supervisor | _fill in_ | _fill in_ |
| Hosting / network | _fill in_ | _fill in_ |

## First 30 minutes, whatever happened

1. **Write down** the time, what you saw and where (alert e-mail, request id, screenshots). Keep notes
   for the whole incident.
2. **Contain** the account or system involved (below). Don't delete anything: logs and the audit trail
   are evidence.
3. **Tell** the incident lead and the finance manager. Decide together whether money movements should
   pause (stop payment runs; hold approvals).
4. **Check the audit chain**: Audit trail → *Verify chain*, or `SELECT platform.verify_audit_chain();`
   (empty means intact).

## Containment actions

| Situation | Action |
|---|---|
| A person's password or authenticator may be known to someone else | Manage Staff → *Reset password* and *Sign out everywhere*; remove their authenticators so they set up new ones. |
| A staff account is being misused | Manage Staff → *Suspend* (ends every session at once). |
| An administrator account is misused | Another administrator suspends it; if none is left, use the Keycloak admin console on the internal admin hostname with the break-glass account. |
| A client secret or the session secret leaked | Generate a new one in the secret store, update Keycloak's client and the service, restart. For `SESSION_SECRET` every session ends. |
| Password guessing from an address (sign-in burst alert) | Block the address at the firewall or in `infra/proxy/nginx.conf`; check which accounts were tried. |
| A change made in Keycloak's console (console-change alert) | Find who did it (Keycloak admin events: who, from where); undo it if it wasn't expected; reset that admin's credentials. |
| Audit trail altered (audit-chain alert) | Treat as serious. Snapshot the database now; compare the broken row with last night's backup (`scripts/restore-drill.sh` with `KEEP=1`); find who has owner access to the database. |
| A stored document no longer matches its SHA-256 | The API refuses to serve it and logs `SECURITY: stored document`. Restore the file from the documents backup and find out how it changed. |
| Ransomware or loss of the server | Rebuild from images; restore the latest backup, then replay WAL to just before the incident (point-in-time recovery); run the restore drill checks before opening to users. |

## Notifying others

- **Personal data exposed or likely exposed:** the data protection supervisor decides on notifying the
  Data Protection Commission and the people affected, as the Data Protection Act, 2012 (Act 843) requires.
  Record the decision either way.
- **Critical information infrastructure:** if the Cyber Security Authority has designated the plant's
  systems, the Cybersecurity Act, 2020 (Act 1038) requires reporting incidents to it within its time limits.
- **Customers:** if their invoices, statements or account links were affected, the finance manager
  decides what to tell them; revoke and reissue account links.
- **Tax:** if issued tax invoices were affected, the finance manager speaks to GRA.

## Afterwards

Within a week: a short written review (what happened, the timeline, what worked, what to change), the
changes made, and this runbook updated.

## Rehearsals

| When | What | Who | Result |
|---|---|---|---|
| Monthly | `scripts/restore-drill.sh` on the latest backup | On-call admin | _record pass/fail_ |
| Twice a year | Tabletop: "an approver's phone with their authenticator is stolen" | Incident lead, finance manager | _record findings_ |
| Twice a year | Tabletop: "the server is encrypted by ransomware at month end" | Incident lead, hosting | _record findings_ |
