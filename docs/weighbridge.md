# Golden Cement weighbridge

The weighbridge works the way SmartPort does. **Every weighing is one ticket**: the truck, its gross (loaded) and tare (empty) weight, and the net between them. A ticket comes from one of two places:

- **The weighbridge software**, through the integration API, under the software's own ticket number. It posts the ticket when the first weight is taken and again, under the same number, when the second is taken, or once when the ticket is complete.
- **Manual entry**, when the scale, its camera or the weighbridge software is down. These tickets get the plant's own numbers (`WBM-2026-000001`), a reason, evidence where the reason calls for it, and the operations supervisor's review afterwards.

Recorded weights never change. A wrong manual entry is **voided** (kept, struck through) or **corrected** by a replacement that voids it in the same step. A ticket from the weighbridge software is the source record: it is never voided here. Everything that happens to a ticket is on its history, which can't be edited.

## What a ticket does

| Operation | First weight | Second weight | What happens |
|---|---|---|---|
| `DISPATCH`: cement out | Tare, the truck empty on arrival | Gross, loaded on the way out | Linked to its loading slip (from the slip number or QR the software sends, or the released slip naming the truck). The tare weighs the slip in; the gross weighs it out and records it **loaded** (nobody presses Mark as loaded). Within the slip's tolerance the truck is **dispatched and billed**, and the distributor gets a text. Outside it, the truck is **held for the sales manager**, who releases it as weighed or sends it back to reload; a reloaded truck is weighed again on a new ticket. |
| `RECEIPT`: material in | Gross, the truck loaded on arrival | Tare, empty after offloading | The net goes **into the raw-material store** once both weights are in. A supplier truck needs its supplier and material; a company truck on a booked pickup takes them from the appointment, and its receipt closes the trip. |

An unpaid truck is not loaded. Manual Entry and the gate show whether sales has cleared the load, without payment amounts, account balances or receipts. Sales/finance must resolve uncleared payments; live checks refresh once they do.

A ticket that can't do its job yet is still recorded and says why: **To match** (no slip, or no supplier and material), **Not cleared by sales** (not sent for loading, not paid, the wrong truck), or **Recorded** (waiting for its second weight). The operator matches it or tries again from the ticket.

Bagged cement is billed by the bags loaded; the weighbridge checks the weight against them. Bulk is billed by the net weight.

## Screens

- **Dashboard** (the weighbridge operator's home): today against the same time yesterday, hour by hour; the scale connection; tickets that need a hand; the latest tickets.
- **Weighbridge**: the live feed of every ticket, filtered by operation, source, outcome and dates. Each ticket opens to its journey, its weights against the slip or waybill, its history and what the reader may do next. ← and → move through the list; P prints the ticket for the driver. Once both weights are in and the truck is cleared, **Waybill** prints the waybill: four copies in one PDF (customer or supplier, driver, gate or stores, office), with the seal numbers of a bulk load and the driver's licence entered first. After the first print the waybill is stored and never changes; blank details are written in by hand.
- **Manual entry**: the registration fills the truck's last tare and driver from its history, and warns of a ticket for the same truck in the last 45 minutes. A dispatch is checked against its loading slip as the scale's would be. Reasons: *Scale down* (needs the supervisor who authorised it), *Camera failure* (needs a photo), *Weighbridge software offline*, *Other* (say what happened). Offline, entries stay on the tablet with their own time and are sent in order when the connection returns, each once. Rapid entry keeps the reason for a queue of trucks during an outage.
- **Manual records**: every manual entry with its review. The supervisor approves or rejects one or a backlog at once (a rejection needs a note; nobody reviews their own entry). **Possible duplicates** lists manual entries that look like another ticket for the same truck, typically the weighbridge software sending, after an outage, trucks the gate already logged by hand; a person resolves each pair.
- **Gate**, **Loading bay** and **Weighbridge register** (the day's tickets, cement out by product, material in, time on site and each dispatch checked against billing, with CSV).

## Who does what

| Role | May |
|---|---|
| Weighbridge operator | See the dashboard, feed, loading bay and register; log manual entries; match tickets; void their own entries while they await review |
| Operations supervisor | Everything above that reads; review manual entries; void or correct any manual entry |
| Finished goods officer | Confirm the bags loaded at the loading bay |
| Gate officer | Let trucks in and out |
| `weighbridge-service` (the site gateway) | Post tickets and the heartbeat (`finance.inventory.write`) |

## Integration API

`POST /api/v1/integration/weighbridge/tickets`, bearer token with `finance.inventory.write`. An `Idempotency-Key` is optional: posting the same ticket again changes nothing anyway.

```json
{
  "ticketNo": "TSP104502",
  "date": "2026-12-01T09:12:00Z",
  "vehicleReg": "GR 4521-22",
  "operation": "DISPATCH",
  "tare": 14880,
  "gross": 44910,
  "status": "Exited",
  "loadingSlipRef": "LS-2026-000144",
  "driver": "Ebo Quansah",
  "scaleName": "Tsopoli weighbridge"
}
```

For a receipt send `"operation": "RECEIPT"` with `supplierCode`, `itemCode` (or `material`), `waybillNo` and `waybillKg`, or `appointmentNo` for a company truck. Weights are kilograms, 500 to 150,000, to 0.1 kg. `status` is the software's own state: `Pending`, `Exited` or `Flagged`. The answer is the ticket as recorded, with its `outcome` and `outcomeNote`.

- A second post with the missing weight completes the ticket and lets it do its job.
- A post that changes a recorded weight is refused with **409**: the record stands; the software issues a new ticket.
- `GET /api/v1/integration/weighbridge/tickets/{ticketNo}` reads a ticket back; `GET /api/v1/integration/weighbridge/vehicles/{reg}` tells the site what the plant knows about a truck.

## The site bridge

`scripts/weighbridge/bridge.py` reads the weighbridge software's ticket feed (SmartPort's `GET /api/tickets?page=1&size=100&sort=oldest`, `{data,count,page,size}`) and posts each ticket as above. It uses the standard library only, including SQLite.

```bash
WB_ONCE=true python3 scripts/weighbridge/bridge.py   # one scan, for commissioning
python3 scripts/weighbridge/bridge.py               # as a service (see weighbridge.service.example)
```

Configure `WB_API_URL`, `WB_API_KEY`, `WB_SOURCE`, `FINANCE_API_URL` and the OIDC token URL, client and secret (template: `scripts/weighbridge/.env.example`). HTTPS is required except on localhost. `WB_WEIGHT_UNIT` is `KG` or `TONNE`. Each source ticket must say what it is (`WB_MOVEMENT_FIELD`, default `movement_type`: `CEMENT_DISPATCH`, `SUPPLIER_RECEIPT`, `COMPANY_COLLECTION` or `NON_MATERIAL`); an unclassified ticket is not sent. `WB_SLIP_FIELD` (default `loading_slip_ref`) or `WB_SLIP_MAP` gives the loading slip; `WB_SUPPLIER_MAP` and `WB_MATERIAL_MAP` map the software's supplier and material names to plant codes.

A ticket typed at the indicator is never sent as a scale ticket: the bridge reports it, and the operator logs it in Manual entry, where the supervisor reviews it. Withdrawn or correction-linked source tickets need a person too.

The outbox keeps every post until the plant accepts it, across restarts, and remembers what it delivered so a full scan doesn't resend it. An outage pauses delivery. A ticket the plant refuses is parked with the plant's reason, with that truck's later posts behind it, while other trucks keep flowing. Resolve it in the plant, then retry:

```bash
python3 scripts/weighbridge/outbox.py --file /var/lib/golden-weighbridge/outbox.sqlite3
python3 scripts/weighbridge/outbox.py --file /var/lib/golden-weighbridge/outbox.sqlite3 --retry 123
```

Don't delete the outbox to clear a hold.

### Heartbeat

After each scan the bridge sends `POST /api/v1/integration/weighbridge/heartbeat`:

```json
{"source":"tsopoli","sourceReachable":true,"pending":0,"parked":0,"scanErrors":0}
```

The dashboard shows the gateway as receiving, offline (no heartbeat for 120 seconds), source unavailable (the software's feed failed) or needing review (a backlog, a parked ticket or a mapping issue), with the latest tickets the software sent. Poll more often than every 120 seconds; the default is 30.

## Site commissioning

Confirm with the weighbridge software's vendor: the ticket feed and its numbering, which field says cement or material, when a ticket is final, how a typed weight is marked, units, and the clock on the weighbridge PC. Agree the loading-slip, supplier and material mappings and the tolerances (Settings: sales weight tolerance, waybill tolerance). Before going live, test with real tickets: a truck weighed in and out, a reweigh after a hold, a supplier delivery, a company pickup, an outage with manual entries and the replay that follows, and the day's register against billing.

## Ticket revisions and intake timing

If an Idempotency-Key is supplied, keep it stable for an exact payload retry and use a new key when the source adds a weight, changes its status or supplies missing mapping details. The site bridge derives the key from the complete normalized payload. Reusing a key for changed data is refused; the same ticket number still refers to the same ticket, and changing a recorded weight remains forbidden.

The connection feed sorts tickets by their latest actual API import, so a truck returning for its second weighing appears at the top again. Its original creation time is preserved. Gateway heartbeat health remains separate from weighing activity.

## Upgrading an older installation

V38 replaces the earlier two-step ticket schema and does not convert its historical tickets. Before upgrading a database that still has those records, back it up and complete a reviewed conversion. The shared test-server deployment now runs `scripts/weighbridge/check-upgrade.sql` before starting the new API and refuses an upgrade with legacy tickets present. The preflight is read-only. Current development databases already have V38 applied; do not reset migration history or change its checksum.


## Gate flow and audit checks

Cement collection follows this sequence: sales confirms and clears the order → a truck is named on an unused loading slip → the gate checks the scheduled day and collection deadline, truck and driver → entry is recorded once → tare weighing → loading → gross weighing → tolerance hold or dispatch/billing → the gate verifies the truck's invoice or issued waybill → physical exit is recorded. Weighbridge dispatch and physical gate exit are separate recorded stages. Company delivery appointments depart when the gate records exit.

- The scanner accepts the complete `/verify/<token>` QR URL, a case-sensitive original slip token, a newer hex token, or a typed slip number. It does not fetch scanned URLs. Older loading-slip tokens remain supported by the public document check.
- Arrival clearance searches as the guard types, as Manual Entry does: part of the slip or order number, the truck, the customer or the driver (`GET /api/v1/operations/gate/slips?q=`). Slips to come in show whether they may enter now and whether sales cleared them (yes or no, no amounts). A truck already in shows its pass and whether it may leave; a slip already used shows when the truck left. A scanned QR is listed first. Picking a slip checks it immediately. A scanner's Enter takes the scan exactly as scanned, never an older match still on screen.
- Only an unused `ISSUED` slip can create an entry. The scheduled date, unexpired collection window, named truck, sales release mode and live funding clearance must permit it. A held or already-used slip does not admit another truck. Equivalent registrations share one on-site entry, including simultaneous requests.
- Supplier deliveries require a supplier and a completed `RECEIVED` ticket from the current visit. Missing mapping, one weight, a rejected manual entry or unresolved clearance blocks exit. The previous visit's ticket cannot clear a returning truck. Other visits require a purpose; an unresolved weighing cannot be bypassed by classifying the vehicle as a visitor.
- The board, scanner, exit dialog and exit API share the same server eligibility rule. The exit dialog refreshes live clearance; losing access or connectivity does not enable exit. The API checks again when recording the departure.
- A dispatched cement truck must present its recorded invoice number, or an already-issued waybill tied to its dispatched ticket. An unrelated or arbitrary reference is rejected. QR verification tokens are resolved to the accepted document number retained on the gate pass. When weighbridge dispatch is enabled, a dispatched ticket from this visit is required. The configured legacy sales-dispatch mode remains supported.
- An unused cancelled loading slip may leave empty; a recorded load or unresolved weighing still blocks release. No gate officer can override a weighbridge or sales hold. Only gate officers record movements; oversight roles read them. Closed gate passes remain immutable.
- Daily history includes arrivals and departures on the selected day, so a truck arriving yesterday and leaving today appears in today's history. The arrivals metric counts arrivals only. V52 adds indexes for completed visits and departure history.

Local automated checks cover the state transitions, QR formats, document matching, previous-visit isolation, duplicate entries, holds, supplier receipt completion, role permissions, live UI refresh and mobile layouts. Physical plate/driver checks and a rehearsal with the site's actual scale remain operational acceptance checks.
