# Superseded API reference

This documents the previous sales-specific intake. Those routes have been removed from the current application. Use `weighbridge.md` for the unified plant interface. Retained for migration/reference only.

# Golden Cement weighbridge and site operations API

## Site survey basis and delivery scope

Based on `Golden_Cement_Site_Survey_Report.docx` in Downloads: report 27 November 2026; visit 26 November 2026; Shadrack, Collins and Lamin; presented to Mr Amorfa. The survey is planning evidence, not confirmation of a working vendor API, indicator port, calibration, bulk operation or exit-weighing practice. Those remain commissioning dependencies.

The implemented API handles cement dispatch, supplier material receipts, company collection trips and non-material journeys separately. Original weighing events and approved receipt adjustments are retained. No raw-material journey triggers sales billing.

The site is a grinding plant with clinker, limestone and gypsum, two cement silos, two packing lines and four bag-loading points. Bulk loading is shown on the DCS; confirm actual use. The WinCC network stays isolated. This API does not connect to WinCC, write plant commands, drive an indicator, open barriers, capture camera images or certify GRA E-VAT invoices. URLs for photos/PDFs are metadata only and are never fetched.

The Desktop SmartPort sample remains an adapter reference: `GET /api/tickets?page=1&size=100&sort=oldest` returns `{data,count,page,size}`. It is not the confirmed Tsopoli software contract and no connection to its external deployment is made automatically.

## Movement flows and safety boundaries

| Movement | First weighing | Second weighing | Result |
|---|---|---|---|
| CEMENT_DISPATCH | Empty tare on arrival | Loaded gross on departure | Explicit sales slip, packing confirmation for bags, tolerance check, hold or normal dispatch/billing; separate checked gate exit. |
| SUPPLIER_RECEIPT | Loaded gross on arrival | Empty tare on departure | Gross minus tare creates a provisional material receipt; warehouse confirms offload before it counts as confirmed. |
| COMPANY_COLLECTION | Empty tare on departure | Loaded gross on return | An open trip is closed by the weighing pair; receipt remains provisional until offload confirmation. No next empty exit is required. |
| NON_MATERIAL | No stock weighing required | No stock weighing required | Record repairs/fuel/other purpose; supervisor closes the trip; no material or sales posting. |

Never infer tare/gross or movement from gate direction. Explicit source classification is mandatory. The cement ticket endpoint will not process or link raw-material/unclassified tickets into sales. All numeric weights received by Golden Cement are kilograms. The bridge can convert a confirmed TONNE feed to kg.

One open site trip per normalised truck registration is enforced across sources. Advisory locks also coordinate incoming cement tickets with site trips. Unresolved cement tickets reserve the truck until checked gate exit. Resolve exceptions before another journey; a source cannot silently reassign a truck or rewrite its trip identity.

The material ledger is a confirmed-receipts ledger, not full warehouse on-hand stock or inventory valuation. Production consumption, opening stock, transfers, physical counts and DCS feeder measurements remain separate inputs. A receipt is not automatically a supplier payable.

## Authentication and responsibilities

Use Keycloak client credentials for the dedicated confidential `weighbridge-service`. Realm templates grant only `finance-api` client roles `billable-events.write` and `read`, exposed as `finance.billable-events.write` and `finance.read`. Production secret placeholder: `${WEIGHBRIDGE_CLIENT_SECRET}`. Existing realms do not auto-import new clients or roles: provision them without resetting users or data.

The first writer registers a source to its OAuth client ID; other clients cannot claim or read it. Source IDs are 1–60 letters/digits/underscores/hyphens. Service writers cannot approve captures, confirm offloads, adjust receipts, edit policy or record gate exit. Secrets/tokens stay server-side.

| Account / role | Site API rights |
|---|---|
| weighbridge-service | Open trips, submit captures/cement tickets, read only its registered sources. |
| weighbridge_supervisor | Read site records, approve manual/missing-tare exceptions, retry cement processing, approve receipt adjustments, close exceptional/non-material trips. |
| warehouse_officer | Read site records and confirm physical offloads. Cannot approve or change captured weights or adjust receipts. |
| gate_officer | Read site records and record checked exits for dispatched cement slips. Cannot release a held load or change stock. |
| sales_manager | Existing sales authority plus site read/review and gate checks. Explicit unmatched sales-slip linking and held-load release stay in the sales workflow. |
| executive / system_admin | Existing settings authority can approve site policy. New operational roles are not automatically assigned to anyone. |

The three operational roles are included in the realm templates and staff role catalogue. Assign named staff only after management confirms responsibilities. These are API capabilities; dedicated warehouse/gate dashboards are not introduced by this change. Existing MFA and audit controls apply. Each capture records the source operator as evidence, while approvals/confirmations record the authenticated platform actor.

Get a token from `/realms/pms/protocol/openid-connect/token` with `grant_type=client_credentials`, client ID and secret. Staff actions require a signed-in staff token with the appropriate permission, never the bridge's service token.

## Cement ticket contract

`POST /api/v1/integration/weighbridge/{source}/tickets`

```json
{
  "phase": "COMPLETED",
  "loadingSlipRef": "LS-2026-000123",
  "ticket": {
    "ticket_no": "WB-2026-009876",
    "movement_type": "CEMENT_DISPATCH",
    "gh_truck_no": "GR 4521-22",
    "tare": "15000",
    "gross": "45000",
    "net": "30000",
    "date": "2026-11-29T08:30:00Z",
    "driver": "Example driver",
    "trailer_no": "TR 1001-26",
    "material": "Bagged cement",
    "file_url": "https://weighbridge.example.test/tickets/WB-2026-009876.pdf"
  }
}
```

Use `Authorization: Bearer <token>` and JSON. `phase` is `WEIGHED_IN` for tare or `COMPLETED` for finalized tare/gross. Omit gross/net for tare. Reuse the same ticket number to complete the transaction. A completed ticket cannot regress to tare-only. The sample's Pending/Exited are gate statuses, not weight finalization.

The ticket inbox commits before sales processing. Matching requires an explicit loading-slip number/QR token; plate, customer, driver and material never select an order. Finalized complete tickets may supply tare if the slip has not yet recorded it. Finalized semantics must be agreed with the vendor. Positive tare, gross greater than tare, nonnegative values, a 2,000,000 kg ceiling and supplied net within 1 kg of gross minus tare are validated. Slip tolerance is a separate configured percentage.

PascalCase ticket/weight aliases from the sample are supported; conflicting aliases reject. Metadata is limited to 100 KB and embedded file bodies are excluded. `movement_type` must explicitly be CEMENT_DISPATCH. Manual flags need source supervisor review status Approved; flagged/rejected/void/deleted/correction-linked tickets go to review. The platform cannot prove scale origin from numeric values alone: vendor controls and capture evidence are a commissioning prerequisite.

HTTP 202 means accepted or updated, not permission to leave. Exact payload/phase/reference retries return 200 with `duplicate:true`. Identity is `(source,ticket_no)`; no Idempotency-Key is required here. Original/revised source payloads are retained. Source timestamps are metadata; sales loading/billing event time is platform processing time.

| Status | Meaning / next action |
|---|---|
| RECEIVED | Durable inbox receipt; retry processing after a transient failure. |
| UNMATCHED | Missing or unknown explicit slip; Sales Manager links it. |
| INVALID | Missing/invalid registration or weights; correct source and resend. |
| WEIGHED_IN | Tare accepted; wait for the finalized weighing. |
| AWAITING_LOADING | Complete weight saved, but bagged load awaits packing confirmation. Confirm loading, then replay the ticket or use the staff retry endpoint. |
| HELD | Weight outside configured sales tolerance; use existing Sales Manager held-truck workflow. |
| DISPATCHED | Sales dispatch/billing accepted under existing billing policy. Physical exit is a separate recorded action. |
| REVIEW_REQUIRED | Classification, source flags, truck conflict, association or business exception needs review. |
| CORRECTION_REQUIRED | A processed/held ticket changed upstream. Review and use controlled financial correction; never automatically reverse an invoice. |

`status` is intake outcome; `currentSlipStatus` reflects later sales release of an originally HELD slip. Bagged loads require LOADED by default; bulk TONNE slips skip bag confirmation. Existing tolerance, credit, order, vehicle and billing rules stay authoritative. Changing the site loader-confirmation policy affects this ticket intake, not every older loading endpoint.

## Cement review, loading and gate APIs

All paths below start with `/api/v1/integration/weighbridge/{source}`:

| Method and path | Purpose / authority |
|---|---|
| GET /tickets?status=UNMATCHED | Latest 100 matching inbox entries. Own-source read scope or WEIGHBRIDGE_VIEW. |
| GET /tickets/{ticketNo} | Original/latest source metadata and current slip state; same read controls. |
| POST /tickets/{ticketNo}/link | Body loadingSlipRef. SALES_APPROVE only; raw-material/unclassified tickets cannot link. Association is committed before normal processing. |
| POST /tickets/{ticketNo}/retry | WEIGHBRIDGE_APPROVE; retry after packing confirmation or resolved transient/business exception. |
| POST /tickets/{ticketNo}/gate-exit | WEIGHBRIDGE_GATE; body reference identifies the checked waybill/exit document. Only a dispatched slip without an unresolved ticket correction may exit. |

Gate exit records actor/time and is idempotent for the same reference. Another reference conflicts. It does not operate a physical barrier or verify E-VAT remotely. It accepts a manager-released held slip once that slip is DISPATCHED. There is no automatic gate exit at weigh-out.

Existing lookup remains `GET /api/v1/integration/loading-slips/{ref}`; expected trucks: `GET /api/v1/integration/loading-slips?date=YYYY-MM-DD`. Existing per-slip weighing/loaded endpoints retain their original Idempotency-Key rules. Confirm bag count and loading point through that existing loading API before retrying a waiting ticket.

A transient processing error can return 500 after inbox receipt committed. Replaying safely resumes it; dispatch and billing side effects share a transaction. Business exceptions remain reviewable in the inbox instead of becoming a partial dispatch.

## Open a raw-material or non-material trip

`POST /api/v1/integration/weighbridge/{source}/trips` (service write scope)

```json
{
  "tripNo": "GC-TRIP-2026-001",
  "movement": "COMPANY_COLLECTION",
  "vehicle": "GC 1001-26",
  "material": "CLINKER",
  "counterparty": "Example quarry",
  "purpose": "Collect clinker",
  "supplierWaybillRef": "SUP-WB-001",
  "supplierNetKg": "30200",
  "metadata": {
    "driver": "Example driver",
    "driver_phone": "+233000000000",
    "trailer_no": "TR 1001-26",
    "indicator_id": "To be confirmed on site"
  }
}
```

Movement must be SUPPLIER_RECEIPT, COMPANY_COLLECTION or NON_MATERIAL. Material receipts require CLINKER, LIMESTONE or GYPSUM and a supplier/origin. New additives need an agreed product/material extension. NON_MATERIAL requires a purpose and no material/supplier weight. Trip number is unique within the source and may be up to 100 characters; use URL-safe identifiers for reliable routing.

Waybill reference/weight are optional comparison evidence; supplier weight never replaces measured net. Metadata supports at most 32 text entries, keys up to 64 and values up to 500 characters; no embedded files. Image/document URLs are references only. An exact repeat returns the existing trip; changing its identity/evidence under the same number conflicts. The response includes the trip, events, receiptLedger, confirmedReceiptKg, tareDifferenceAlert and supplierDifferenceKg where applicable. Trip/event submissions return 202 for both first receipt and safe replay; they do not use the cement response's duplicate flag.

## Submit immutable weighing events

`POST /api/v1/integration/weighbridge/{source}/trips/{tripNo}/events`

```json
{
  "eventKey": "GC-TRIP-2026-001-first",
  "type": "FIRST_WEIGHT",
  "weightKg": "14000",
  "at": "2026-11-29T08:00:00Z",
  "operator": "Named weighbridge operator",
  "captureMethod": "SCALE",
  "evidenceRef": "Original scale slip WB-001"
}
```

Send SECOND_WEIGHT under another stable event key at the actual later weighing. For this company example, weightKg 44200 produces netKg 30200. Supplier first/second weights are reversed: 44200 gross first, 14000 tare second. Both produce PROVISIONAL receipts with confirmedReceiptKg zero.

Each event requires actual source time with offset, source operator, capture method SCALE or MANUAL, and a ticket/evidence reference. Weight is positive kg, at most 2,000,000 with at most three decimal places. Future times beyond five minutes reject; second capture cannot predate the first. Synchronise site clocks; delayed historical captures are allowed and remain subject to trip/order controls.

Event keys are unique per trip. Replays with the same event content are safe even after confirmation. A changed event under the same key conflicts; original weights cannot be overwritten. Use the approved adjustment workflow for confirmed material receipts. Events are retained with status APPLIED or REVIEW_REQUIRED; HTTP acceptance does not mean that weight was applied.

MANUAL capture always needs a platform supervisor's approval. Missing first weight, duplicate first capture, negative/impossible net or reversed chronology remains review-required. A company loaded return without departure tare does not create stock. Non-material weight events remain review-only and never create a receipt.

## Supervisor review and warehouse offload

The following paths start with `/api/v1/integration/weighbridge/{source}/trips/{tripNo}`. Staff authority is required, never the service token.

| Method and path | Body / control |
|---|---|
| POST /events/{eventId}/approve | WEIGHBRIDGE_APPROVE; reason required. Optional storedTareKg is allowed only for a company SECOND_WEIGHT missing its departure weighing. |
| POST /confirm-offload | WAREHOUSE_RECEIVE; reference required. PROVISIONAL becomes CONFIRMED; append the receipt once and record actor/time. |
| POST /adjustments | WEIGHBRIDGE_APPROVE; entryKey, signed deltaKg and evidence-based reason. Only confirmed material receipts; no negative resulting receipt. |
| POST /close | WEIGHBRIDGE_APPROVE; reference is the closure reason. Close a non-material/abandoned incomplete trip; cannot discard a provisional/confirmed material receipt. |

```json
{
  "reason": "Missing departure weighing; verified stored-tare certificate ABC",
  "storedTareKg": "14000"
}
```

Approval records the authenticated reviewer and reason; stored tare is retained through the approval audit and trip record. Approval cannot make invalid chronology or an impossible net valid. Inspect the returned event state after approval. Source-provided review status does not bypass this local manual-trip approval.

```json
{ "reference": "Warehouse offload confirmation WH-001" }
```

Repeat confirmation with the same reference is safe; a different reference conflicts. Only after this action does the receipt ledger contribute to confirmedReceiptKg. This is not an automatic accounts payable or full inventory ledger posting.

```json
{
  "entryKey": "WH-ADJ-001",
  "deltaKg": "-150",
  "reason": "Verified 150 kg retained material; approved warehouse evidence WH-002"
}
```

Example from the survey: 14.00 t empty departure and 44.20 t loaded return yield 30.20 t provisional; offload confirmation makes it confirmed. A later empty tare of 14.15 t triggers a comparison, not proof of retained material. Fuel, mud, water, passengers and scale drift can explain differences. Only an approved -150 kg adjustment changes the confirmed receipt to 30.05 t. Original gross/tare/net remain unchanged. An immediate post-offload weighing is still a site operating decision.

## Operational reads and site policy

| Method and path | Purpose |
|---|---|
| GET /api/v1/integration/weighbridge/{source}/trips | Latest 100 trips. Service restricted to owning source; staff needs WEIGHBRIDGE_VIEW. |
| GET /api/v1/integration/weighbridge/{source}/trips?overdue=true | Open trips older than the configured limit. Operations must poll/monitor it; no automatic SMS/email alert job is delivered. |
| GET /api/v1/integration/weighbridge/{source}/trips/{tripNo} | Captures, approvals, original net, receipt/adjustment ledger, comparison evidence and confirmed receipt kg. |
| GET /api/v1/integration/weighbridge/{source}/receipts/summary | Confirmed receipts plus approved adjustments grouped by material for that source. Not full stock on hand. |
| GET /api/v1/integration/weighbridge/site-policy | View approved-by/time and current settings; WEIGHBRIDGE_VIEW or SETTINGS_EDIT. |
| PUT /api/v1/integration/weighbridge/site-policy | SETTINGS_EDIT only; audited change. |

```json
{
  "openTripHours": 24,
  "tareAlertKg": "150",
  "requireLoaderConfirmation": true
}
```

The policy is site-wide. Schema defaults are 24 hours, 0 kg tare-change threshold and loader confirmation enabled; approved_by/approved_at are initially empty. These are development defaults, not agreed management tolerances. Management must sign off and an authorised settings account must configure them before activation. Open-trip hours range 1–720. Sales load-weight percentage is the existing sales setting and is not replaced by tareAlertKg. Survey 0.5% and worked tonnages are illustrations, never automatic production settings.

Tare comparison uses the preceding recorded trip for the same normalised vehicle. A warning never adjusts old stock. supplierDifferenceKg is measured net minus optional supplier net and does not substitute the waybill weight.

## Automatic polling and persistent on-site queue

The Python bridge uses standard library only, including SQLite. Export configuration from `scripts/weighbridge/.env.example`; the template is not auto-loaded.

```bash
python3 scripts/weighbridge/bridge.py
WB_ONCE=true python3 scripts/weighbridge/bridge.py
```

Required: WB_API_URL, WB_API_KEY, WB_SOURCE, FINANCE_API_URL, OIDC_TOKEN_URL, OIDC_CLIENT_ID, OIDC_CLIENT_SECRET. Both APIs require HTTPS except localhost. TLS verification is on; redirects are refused, timeout is 30 seconds, responses at most 5 MB. Tokens/secrets are not printed. Only run one bridge instance per outbox/source.

WB_WEIGHT_UNIT is KG or explicitly TONNE. WB_MOVEMENT_FIELD defaults to movement_type. Unclassified records fail closed. WB_DEFAULT_MOVEMENT=CEMENT_DISPATCH may only be used for a vendor-confirmed feed containing exclusively cement pickups; never set it for a mixed feed. Material routing is explicit, not based on ticket gate status or weight order.

For cement, WB_SLIP_FIELD defaults to loading_slip_ref. WB_SLIP_MAP may point to an approved JSON mapping such as `{ "WB-001":"LS-2026-000123" }`. Positive gross greater than positive tare means COMPLETED in the sample mapping; the vendor must confirm those fields mean finalized measurements. Adapt the mapping if the installed software differs.

For material trips, the bridge maps source ticket_no/TicketNo to tripNo, gh_truck_no/GhTruckNo to vehicle, raw_material to CLINKER/LIMESTONE/GYPSUM, supplier to counterparty and purpose to purpose. Optional supplier_waybill_ref and supplier_net provide comparison evidence. Driver/trailer/photo/indicator/calibration references are text metadata. Required capture fields are first_weighed_at, second_weighed_at, first_operator, second_operator and capture_method=SCALE/MANUAL for each available weight. Missing evidence must not be invented. Stable event keys are ticket number plus -first/-second. Flagged, rejected, voided, deleted or correction-linked material source records require operator review rather than automatic import. A source manual flag forces MANUAL approval. The actual vendor mapping must be verified with real samples.

Before authenticating/delivering, the bridge commits each mapped request to WB_OUTBOX. Default relative path is `.local/weighbridge-outbox.sqlite3`; the systemd template uses `/var/lib/golden-weighbridge/outbox.sqlite3`, creates a protected StateDirectory and uses umask 0077. Queue/database files contain operational/personal data: restrict host access, back up securely and retain for the agreed period. SQLite WAL and synchronous FULL protect committed queued requests on restart; never remove its database/WAL files to fix a delivery issue.

Requests drain in order and are removed only after a successful platform response. A failed head remains; later deliveries wait. Already queued requests can drain even if the source API subsequently fails. If the platform or token server is unavailable, the accessible source feed is still captured first. If the source is also unavailable, new measurements cannot be captured by this poller: the installed weighing system must retain them locally. This is not a replacement scale driver or offline tunnel/tablet UI.

Polling defaults to 30 seconds (minimum 10), with 0.1 second between successful sends. 401 refreshes once; 429/502/503/504 use bounded retries. A persistent error remains queued for another scan. All visible pages are reconciled in oldest order because the sample has no updated_since cursor; late changes are caught and exact replays remain safe. Above 100,000 pending/held requests the queue refuses new entries without evicting old ones; monitor disk, queue growth and source retention. Large installations need a vendor-supported incremental feed.

```bash
# Stop the bridge before local queue administration.
python3 scripts/weighbridge/outbox.py --file /var/lib/golden-weighbridge/outbox.sqlite3
# Hold a reviewed poison record without deleting it; records remain locally available.
python3 scripts/weighbridge/outbox.py --file /var/lib/golden-weighbridge/outbox.sqlite3 \
  --hold 123 --reason "Supervisor reviewing upstream corrected weight"
# Restore it to the pending delivery order after resolving the exception.
python3 scripts/weighbridge/outbox.py --file /var/lib/golden-weighbridge/outbox.sqlite3 --retry 123
```

Holding a request can allow later dependent requests to run, so review/hold its dependent records too where necessary. Queue actions retain reasons; this host-level maintenance is not a substitute for authenticated platform approvals. Logs show a blocked queue ID; inspect source evidence locally without printing secrets. A changed material event under an old event key returns a conflict and must be reviewed; do not silently mutate its weights or discard the queued revision.

The sample hides soft-deleted tickets. Disappearance is not a deletion signal; require a provider callback/reconciliation feed including withdrawals. Corrections after import must use explicit reviewed adjustments/financial corrections. Source PDFs are not archived by the bridge.

## Commissioning and remaining external dependencies

1. Obtain indicator/scale make, model, capacity/deck count, calibration evidence, available ports, installed software/vendor/version and the actual supported API/database contract. Direct RS-232/485 capture and replacement ticket-printing software are not supplied by the API poller.
2. Obtain a week of supplier/company/cement tickets; confirm stable identities, KG/TONNE, finalized-weight meaning, per-capture times/operators, manual flags, correction/deletion semantics and retention. Verify cement exit practice and bulk operation instead of assuming them.
3. Approve LAN/outbound HTTPS, gateway host, internet, UPS, disk/outbox capacity, access control, backups and clock synchronisation (UTC/offset timestamps; Africa/Accra display). Keep the WinCC PC isolated with no internet/Wi-Fi.
4. Create service credentials and operational realm roles without realm reset. Assign named supervisors, warehouse and gate staff. Approve site policy, sales tolerance, exception rules, bag mass/grades and four loading-point identifiers.
5. Confirm explicit QR/slip mapping, actual bag counting/loader confirmation, supplier material mapping and source capture evidence. Do not enable a default cement movement on a mixed feed.
6. UAT: cement tare/completion, bagged and active bulk loads, loading wait/retry, hold/release, checked gate exit, unmatched and raw-material misrouting, duplicate delivery, revision and source ownership. Review invoice policy and E-VAT/document sequence separately with accounts/security.
7. UAT: supplier gross-first, company tare-first, missing departure/stored-tare approval, manual event approval, provisional receipt, offload confirmation/replay, approved stock adjustment/replay, supplier difference, tare drift, overdue and non-material trips. Verify no sales billable item is created for raw material.
8. Test source outage, platform outage, host/bridge restart and recovery, blocked queue review, disk/capacity alert and source retention. Reconcile ticket/receipt totals without duplicate effects. Only activate supervised live intake after these checks are signed off.

Any later DCS extraction needs separate management/Pengfei agreement, confirmed WinCC version/licence/tag list and approved read-only gateway/network design. No plant commands, alarm acknowledgement or setpoint changes may be sent by this integration. Feeder resets, invalid flow readings and silo metre-to-tonne conversion need separate validation; none is silently used as inventory here.

Database changes V23–V27 add ticket intake/revisions, movement/event/receipt ledgers, site policy, gate exits and supporting evidence. Existing historical financial records are not reset. Local software verification does not prove the physical scale, camera, printer, DCS or external tax/payment services are commissioned.

## Local verification record

On 29 November 2026, the full backend suite passed 71 tests; the bridge suite passed 12 tests. Coverage includes supplier/company weight order, manual and stored-tare review, offload confirmation, adjustment replay, source ownership, role restrictions, truck concurrency, supplier differences, loading wait/retry, held gate exit and persistent queue recovery. The final ticket validation changes also passed the targeted sales/web checks. Generated OpenAPI/client types, repository type checks and production realm validation passed. The updated local API health check is UP. No external scale, tax service, DCS or live vendor endpoint was used for these checks.
