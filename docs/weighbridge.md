# Golden Cement weighbridge

The weighbridge works the way SmartPort does. **Every visit is one ticket**: the truck, its gross (loaded) and tare (empty) weight, and the net between them. The plant has **two weighbridges**: the **entry bridge** weighs trucks coming in, the **exit bridge** weighs them going out, and the two weighings of one visit meet on one ticket. A ticket comes from one of two places:

- **The weighbridge software**, through the integration API, under the software's own ticket number. It posts the ticket when the first weight is taken and again, under the same number, when the second is taken, or once when the ticket is complete. When the exit bridge numbers its weighing apart, its post completes the visit's ticket from the entry bridge and its number is kept on that ticket.
- **Manual entry**, when the scale, its camera or the weighbridge software is down. These tickets get the plant's own numbers (`WBM-2026-000001`), a reason, evidence where the reason calls for it, and the operations supervisor's review afterwards.

Recorded weights never change. A wrong manual entry is **voided** (kept, struck through) or **corrected** by a replacement that voids it in the same step. A ticket from the weighbridge software is the source record: it is never voided here. Everything that happens to a ticket is on its history, which can't be edited.

## What a ticket does

| Operation | First weight | Second weight | What happens |
|---|---|---|---|
| `DISPATCH`: cement out | Tare, the truck empty on arrival, at the entry bridge | Gross, loaded on the way out, at the exit bridge | Linked to its loading slip (from the slip number or QR the software sends, or the released slip naming the truck). The tare weighs the slip in; the gross weighs it out and records it **loaded** (nobody presses Mark as loaded). Within the slip's tolerance the truck is **dispatched and billed**, and the distributor gets a text. Outside it, the truck is **held for the sales manager**, who releases it as weighed or sends it back to reload; a reloaded truck is weighed again on a new ticket. |
| `RECEIPT`: material in | Gross, the truck loaded on arrival, at the entry bridge | Tare, empty after offloading, at the exit bridge | The net goes **into the raw-material store** once both weights are in. A supplier truck needs its supplier and material; a company truck on a booked pickup takes them from the appointment, and its receipt closes the trip. |

An unpaid truck is not loaded. Manual Entry and the gate show whether sales has cleared the load, without payment amounts, account balances or receipts. Sales/finance must resolve uncleared payments; live checks refresh once they do.

A ticket that can't do its job yet is still recorded and says why: **To match** (no slip, or no supplier and material), **Not cleared by sales** (not sent for loading, not paid, the wrong truck), or **Recorded** (waiting for its second weight). The operator matches it or tries again from the ticket.

Bagged cement is billed by the bags loaded; the weighbridge checks the weight against them. Bulk is billed by the net weight.

## Entry and exit bridges

- **Which bridge.** The software may say so (`bridge`: `ENTRY` or `EXIT`). Otherwise the scale's name decides: Settings → *Entry weighbridge (scale names)* and *Exit weighbridge (scale names)*, or failing those a scale named with ENTRY/IN or EXIT/OUT. A scale that is neither is treated as one weighbridge taking both weights, as before.
- **The right way round.** A single weight from a known bridge is taken as what that bridge weighs for the job: at the entry bridge an empty cement truck or a loaded delivery, at the exit bridge the reverse.
- **One ticket per visit.** The exit bridge's weighing completes the truck's open ticket: same truck, same job, one weight still missing, weighed in within the last 48 hours, on the same slip (or none), and not on a visit the gate has already closed. Its own number is kept as the ticket's second number; sending it again changes nothing, and a different weight under it is refused.
- **A loaded weight that isn't above the empty one** is never joined. It is kept on a ticket of its own, *Recorded*, with the reason, and the truck stays where it was.
- **The empty-weight check.** Each tare is compared with the truck's usual one: a company truck's stored empty weight (within *Company truck empty-weight tolerance*, 100 kg), or the middle of any other truck's last five empty weights in six months, once it has two (within *Flag an empty weight off the truck's usual by more than*, 500 kg). Off by more, the ticket, the bridges board and the gate say how far and what to check. **It never stops the truck.**
- **Each weight on its own.** A ticket records, for each weight, the bridge, the time, who weighed it and whether the scale sent it or it was logged by hand. Weights and their details never change once recorded.
- **One bridge down.** Manual entry logs one weighing at a time (see Screens). A scale ticket whose other weight was logged by hand goes to the supervisor's review like any manual entry; either bridge can stand in for the other.

## Screens

- **Dashboard** (the weighbridge operator's home): today against the same time yesterday, hour by hour; the scale connection; tickets that need a hand; the latest tickets.
- **Weighbridge**: **the two bridges** side by side (each, or both, at its own screen: `?bridge=ENTRY` or `?bridge=EXIT`). The entry bridge lists the trucks the gate let in that are not weighed yet; the exit bridge lists the trucks weighed once, with that weight, where they are (loading at their point, loaded and ready, held, offloading) and what the slip expects, ready loaded first. Each lane lists what it weighed in the last 12 hours, and **By hand** opens Manual entry for that truck at that bridge. Below it, the live feed of every ticket, filtered by operation, source, outcome and dates. Each ticket opens to its journey, its weights against the slip or waybill, its history and what the reader may do next. ← and → move through the list; P prints the ticket for the driver. Once both weights are in and the truck is cleared, **Waybill** prints the waybill: four copies in one PDF (customer or supplier, driver, gate or stores, office), with the seal numbers of a bulk load and the driver's licence entered first. After the first print the waybill is stored and never changes; blank details are written in by hand.
- **Manual entry**: **Weighing** is *Both weights*, *Entry bridge* or *Exit bridge*. For a truck already weighed once on this visit it switches to the bridge still to weigh it, shows the first weight with its bridge, time and weigher, and the net as the second is typed; its slip comes with it. It refuses, as the API does, both weights for a truck weighed once, a loaded cement weight with no empty one, the other bridge's weight twice, and a loaded weight not above the empty one. The empty weight is shown against the truck's usual one. A correction always carries both weights. The registration fills the truck's last tare and driver from its history, and warns of a ticket for the same truck in the last 45 minutes (not the truck's own first weighing that this one completes). A dispatch is checked against its loading slip as the scale's would be. Reasons: *Scale down* (needs the supervisor who authorised it), *Camera failure* (needs a photo), *Weighbridge software offline*, *Other* (say what happened). Offline, entries stay on the tablet with their own time and are sent in order when the connection returns, each once. Rapid entry keeps the reason for a queue of trucks during an outage.
- **Manual records**: every manual entry with its review. The supervisor approves or rejects one or a backlog at once (a rejection needs a note; nobody reviews their own entry). **Possible duplicates** lists manual entries that look like another ticket for the same truck, typically the weighbridge software sending, after an outage, trucks the gate already logged by hand; a person resolves each pair.
- **Gate**, **Loading bay** and **Weighbridge register** (the day's tickets, cement out by product, material in, time on site and each dispatch checked against billing, with CSV).

## Who does what

| Role | May |
|---|---|
| Weighbridge operator | See the dashboard, feed, loading bay and register; log manual entries; match tickets; void their own entries while they await review |
| Operations supervisor | Everything above that reads; review manual entries; void or correct any manual entry |
| Finished goods officer | Confirm the bags loaded at the loading bay |
| Gate officer | Let trucks in and out |
| `weighbridge-service` (the site gateway) | Post tickets and the heartbeat to the shared endpoint (`finance.weighbridge.write`), read loading slips (`finance.read`) |
| `weighbridge-entry`, `weighbridge-exit` (the scale PCs) | Send their own scale's tickets and heartbeat (`finance.weighbridge.write`, each bound to its scale) |
| System administrator | Name a scale PC, bind it to its service account, switch it off |

## Integration API

`POST /api/v1/integration/weighbridge/tickets`, bearer token with `finance.weighbridge.write` (`finance.inventory.write` is still accepted). An `Idempotency-Key` is optional: posting the same ticket again changes nothing anyway.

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
  "scaleName": "Entry weighbridge",
  "bridge": "ENTRY"
}
```

For a receipt send `"operation": "RECEIPT"` with `supplierCode`, `itemCode` (or `material`), `waybillNo` and `waybillKg`, or `appointmentNo` for a company truck. Weights are kilograms, 500 to 150,000, to 0.1 kg. `status` is the software's own state: `Pending`, `Exited` or `Flagged`. The answer is the ticket as recorded, with its `outcome` and `outcomeNote`.

- A second post with the missing weight completes the ticket and lets it do its job, under the same number or, from the exit bridge, under its own (see *Entry and exit bridges*).
- `bridge` is optional: `ENTRY` (also `IN`, `ENTRANCE`) or `EXIT` (also `OUT`). Without it, the scale name decides.
- A post that changes a recorded weight is refused with **409**: the record stands; the software issues a new ticket.
- `GET /api/v1/integration/weighbridge/tickets/{ticketNo}` reads a ticket back; `GET /api/v1/integration/weighbridge/vehicles/{reg}` tells the site what the plant knows about a truck.

## The two scale PCs

The entry and exit weighbridges each have their own PC. Each PC sends its own tickets under its own numbers to its own address, `scaleId` `entry` or `exit`. The two PCs may number the same way: the plant keeps each PC's number as a plant number (`ENTRY-1001`, `EXIT-1001`), so they never collide. The entry PC's weighing opens the visit's ticket; the exit PC's weighing completes it (see *Entry and exit bridges*), and its number is kept on that ticket.

Every call needs a bearer token (client credentials) from the PC's own service account: `weighbridge-entry` for the entry scale, `weighbridge-exit` for the exit scale. Each carries only `finance.weighbridge.write`, and each scale accepts only its own account, so one PC can never send as the other. To bind a replacement PC's account: `PATCH /api/v1/operations/weighbridge/scales/{scaleId}` with `{"clientId": "…"}` (system administrator). `{"enabled": false}` switches a scale off: its tickets are refused until it is switched on.

| Method | Path under `/api/v1/integration/scales/{scaleId}` | What it does |
|---|---|---|
| `GET` | (none) | Checks in: the scale, its state and the plant's clock (`serverTime`) |
| `POST` | `/tickets` | A ticket under the PC's number. **201** when new, **200** when already received |
| `PUT` | `/tickets/{ticketNo}` | The same ticket again with its added weight or status. **200** |
| `GET` | `/tickets/{ticketNo}` | The ticket as the plant recorded it, with the visit it belongs to |
| `GET` | `/tickets?page=1&size=20&sort=newest&from=&to=&q=` | The PC's tickets, `{data, count, page, size}`, to reconcile. `sort=oldest` works through them in order; `from`/`to` bound when the plant received them; `size` up to 200 |
| `POST` | `/heartbeat` | `{"sourceReachable": true, "pending": 0, "parked": 0, "scanErrors": 0, "agent": "Databridge 4"}`, all optional |
| `GET` | `/vehicles/{reg}` | What the plant knows about the truck |

A ticket:

```json
{
  "ticketNo": "104502",
  "date": "2026-12-11T09:12:00Z",
  "vehicleReg": "GR 4521-22",
  "operation": "DISPATCH",
  "tare": 14880,
  "status": "Pending",
  "loadingSlipRef": "LS-2026-000144",
  "driver": "Ebo Quansah",
  "operator": "Ama Owusu"
}
```

- **Field names.** The plant's names above, or Databridge's (`TicketNo`, `GhTruckNo`, `Date`, `Gross`, `Tare`, `Net`, `Weight`, `Operation`, `Status`, `Driver`, `Operator`) or snake_case (`ticket_no`, `gh_truck_no`, `loading_slip_ref`, `supplier_code`, `item_code`, `waybill_no`, `waybill_kg`, `appointment_no`, `driver_phone`, `trailer_no`, `scale_name`). Two names for one field must agree. **An unknown field is refused (422)**, so a misspelt field never goes missing quietly.
- **Weights** in kg, 500 to 150,000, to 0.1 kg. `0` or empty means not taken yet. One `weight` is the reading this scale took: its bridge says whether it is loaded or empty. A `net` sent with both weights must be gross less tare.
- **`operation`**: `DISPATCH` (also `CEMENT_DISPATCH`) or `RECEIPT` (also `SUPPLIER_RECEIPT`, `COMPANY_COLLECTION`). A direction (`IN`, `OUT`) is not accepted: the scale's bridge already says that. A receipt needs `supplierCode` and `itemCode` (or `material`), or `appointmentNo` for a company truck.
- **`date`**: with a time zone, or without one in Ghana time (`2026-12-11 09:12:00`). Without a date, the time it arrives. More than 5 minutes ahead or 30 days back is refused: check the PC's clock against `serverTime`.
- **`bridge`** is optional and must be the scale's own. A typed weight (`manual: true`, or a `captureMethod` other than `SCALE`) is refused: log it in Manual entry.
- **Sending again** changes nothing. A recorded weight that comes back different is refused with **409**: the record stands, and the software issues a new ticket. An `Idempotency-Key` is optional; with one, a retry replays the first answer (`Idempotent-Replayed: true`).
- **Evidence.** Every changed submission is kept exactly as sent, and never changed.

Errors are `application/problem+json` with a `code`: `SCALE_PAYLOAD`, `MANUAL_SCALE_READING`, `WRONG_BRIDGE`, `SCALE_DISABLED`, `BAD_WEIGHT`, `BAD_TIME`, and the plant's own ticket rules. 403 means the token isn't the scale's account; 404, an unknown scale or ticket.

**On the screens.** The dashboard's *Scale connection* shows each PC: receiving, not connected yet, heartbeat overdue (none for 120 seconds), scale feed unavailable, review needed (a queue or held tickets), or switched off. `GET /api/v1/operations/weighbridge/scales` gives the same for the plant's own tools.

## The site bridge

`scripts/weighbridge/bridge.py` reads the weighbridge software's ticket feed (SmartPort's `GET /api/tickets?page=1&size=100&sort=oldest`, `{data,count,page,size}`) and posts each ticket as above. It uses the standard library only, including SQLite.

```bash
WB_ONCE=true python3 scripts/weighbridge/bridge.py   # one scan, for commissioning
python3 scripts/weighbridge/bridge.py               # as a service (see weighbridge.service.example)
```

On a scale PC set `WB_SCALE_ID` (`entry` or `exit`): tickets and the heartbeat then go to that scale's own addresses (see *The two scale PCs*). Configure `WB_API_URL`, `WB_API_KEY`, `WB_SOURCE`, `FINANCE_API_URL` and the OIDC token URL, client and secret (template: `scripts/weighbridge/.env.example`). HTTPS is required except on localhost. `WB_WEIGHT_UNIT` is `KG` or `TONNE`. Each source ticket must say what it is (`WB_MOVEMENT_FIELD`, default `movement_type`: `CEMENT_DISPATCH`, `SUPPLIER_RECEIPT`, `COMPANY_COLLECTION` or `NON_MATERIAL`); an unclassified ticket is not sent. `WB_SLIP_FIELD` (default `loading_slip_ref`) or `WB_SLIP_MAP` gives the loading slip; `WB_SUPPLIER_MAP` and `WB_MATERIAL_MAP` map the software's supplier and material names to plant codes.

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

V72 adds the two scale PCs (`weighbridge.scales`, `scale_tickets`, and the append-only `scale_submissions`), bound to `weighbridge-entry` and `weighbridge-exit`. Tickets sent to the shared endpoint keep working as before. The realm gains the `weighbridge.write` role and the two PC accounts; an existing Keycloak needs `node scripts/sync-realm.mjs` (with `KEYCLOAK_URL` and the admin password) to add them, which also lets `weighbridge-service`'s roles reach its token. Production secrets: `${WEIGHBRIDGE_ENTRY_CLIENT_SECRET}`, `${WEIGHBRIDGE_EXIT_CLIENT_SECRET}`.

V53 adds the two bridges: each weight's bridge, time, weigher and source, the exit bridge's own number, the link to the gate pass, and the empty-weight and gate notes. Existing tickets keep their weights; their weight times come from their history, and their bridge stays blank (one weighbridge).


## Gate flow and audit checks

Cement collection follows this sequence: sales confirms and clears the order → a truck is named on an unused loading slip → the gate checks the scheduled day and collection deadline, truck and driver → entry is recorded once → tare weighing → loading → gross weighing → tolerance hold or dispatch/billing → the gate verifies the truck's invoice or issued waybill → physical exit is recorded. Weighbridge dispatch and physical gate exit are separate recorded stages. Company delivery appointments depart when the gate records exit.

- The scanner accepts the complete `/verify/<token>` QR URL, a case-sensitive original slip token, a newer hex token, or a typed slip number. It does not fetch scanned URLs. Older loading-slip tokens remain supported by the public document check.
- Arrival clearance searches as the guard types, as Manual Entry does: part of the slip or order number, the truck, the customer or the driver (`GET /api/v1/operations/gate/slips?q=`). Slips to come in show whether they may enter now and whether sales cleared them (yes or no, no amounts). A truck already in shows its pass and whether it may leave; a slip already used shows when the truck left. A scanned QR is listed first. Picking a slip checks it immediately. A scanner's Enter takes the scan exactly as scanned, never an older match still on screen.
- **Each visit's weights are on the board.** The gate pass links to the ticket of that visit: the board shows the empty weight, then the net; the pass shows each weight with its bridge and time, the net against the slip, the loading point, and the empty-weight note when there is one.
- **Weighed in with no gate record.** A cement truck (or a truck outside the company fleet) weighed coming in while the gate has no record of it is flagged on its ticket. The gate lists these trucks; **Record entry** puts the slip into Arrival clearance, which says *Record {truck} coming in* with when and where it was weighed. The guard checks the plate and records the entry late; the pass says so, and the ticket is linked to it. A supplier truck is recorded through *Other vehicle in*. A slip already weighed in without such a flag still admits nobody (`SLIP_IN_USE`).
- Only an unused `ISSUED` slip can create an entry (or, as above, a slip weighed in before the gate recorded it). The scheduled date, unexpired collection window, named truck, sales release mode and live funding clearance must permit it. A held or already-used slip does not admit another truck. Equivalent registrations share one on-site entry, including simultaneous requests.
- Supplier deliveries require a supplier and a completed `RECEIVED` ticket from the current visit. Missing mapping, one weight, a rejected manual entry or unresolved clearance blocks exit. The previous visit's ticket cannot clear a returning truck. Other visits require a purpose; an unresolved weighing cannot be bypassed by classifying the vehicle as a visitor.
- The board, scanner, exit dialog and exit API share the same server eligibility rule. The exit dialog refreshes live clearance; losing access or connectivity does not enable exit. The API checks again when recording the departure.
- A dispatched cement truck must present its recorded invoice number, or an already-issued waybill tied to its dispatched ticket. An unrelated or arbitrary reference is rejected. QR verification tokens are resolved to the accepted document number retained on the gate pass. When weighbridge dispatch is enabled, a dispatched ticket from this visit is required. The configured legacy sales-dispatch mode remains supported.
- An unused cancelled loading slip may leave empty; a recorded load or unresolved weighing still blocks release. No gate officer can override a weighbridge or sales hold. Only gate officers record movements; oversight roles read them. Closed gate passes remain immutable.
- Daily history includes arrivals and departures on the selected day, so a truck arriving yesterday and leaving today appears in today's history. The arrivals metric counts arrivals only. V52 adds indexes for completed visits and departure history.

Local automated checks cover the state transitions, QR formats, document matching, previous-visit isolation, duplicate entries, holds, supplier receipt completion, role permissions, live UI refresh and mobile layouts. Physical plate/driver checks and a rehearsal with the site's actual scale remain operational acceptance checks.
