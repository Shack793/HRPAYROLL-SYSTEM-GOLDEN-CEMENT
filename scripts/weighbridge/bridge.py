#!/usr/bin/env python3
"""Read the weighbridge software's ticket feed (SmartPort's) and send each ticket to the plant system.

Each ticket goes under the software's own number: once when its first weight is taken, and again when the
second is, or once complete. The plant system fills in the missing weight on the same ticket, and decides
what the ticket does from its loading slip (cement), supplier (raw materials) or booked trip (company trucks).
A ticket sent again after an outage is recorded once; a recorded weight that comes back different is refused.

Only weights the scale took are sent. A ticket typed at the indicator is never passed off as a scale ticket:
it is reported for the operator to log in Manual entry, where the supervisor reviews it. A ticket the plant
refuses is parked with the plant's reason, with that truck's later posts behind it, while other trucks flow.

No remote credentials are embedded. Standard library only.
"""
import hashlib, json, os, re, time, urllib.request, urllib.parse, urllib.error
from decimal import Decimal, InvalidOperation
from pathlib import Path
import sys
sys.path.insert(0, str(Path(__file__).parent))
from outbox import Outbox, Refused

TICKETS = '/api/v1/integration/weighbridge/tickets'
HEARTBEAT = '/api/v1/integration/weighbridge/heartbeat'
SCALE_ID = re.compile(r'^[a-z][a-z0-9]{0,14}$')
MOVEMENTS = ('CEMENT_DISPATCH', 'SUPPLIER_RECEIPT', 'COMPANY_COLLECTION', 'NON_MATERIAL')


def scale_id(value):
    """WB_SCALE_ID: this PC's scale in the plant (entry or exit), or none for the shared gateway endpoints."""
    if not value or not value.strip(): return None
    scale = value.strip().lower()
    if not SCALE_ID.match(scale): raise ValueError('WB_SCALE_ID is the scale id in the plant, for example entry or exit')
    return scale


def paths(scale):
    """Where tickets and the heartbeat go: the scale's own endpoints, or the shared gateway's."""
    if not scale: return TICKETS, HEARTBEAT
    return f'/api/v1/integration/scales/{scale}/tickets', f'/api/v1/integration/scales/{scale}/heartbeat'


def required(name):
    value = os.environ.get(name)
    if not value: raise ValueError(f'{name} is required')
    return value


def request(url, headers, body=None):
    req = urllib.request.Request(url, data=body, headers=headers)
    # Deliberately do not follow redirects: never forward integration credentials to another host.
    class NoRedirect(urllib.request.HTTPRedirectHandler):
        def redirect_request(self, *args, **kwargs): return None
    try:
        response = urllib.request.build_opener(NoRedirect()).open(req, timeout=30)
    except urllib.error.HTTPError as error:
        try:
            error.problem = json.loads(error.read(64 * 1024))
        except (ValueError, OSError):
            error.problem = {}
        finally:
            error.close()
        raise
    with response:
        data = response.read(5 * 1024 * 1024 + 1)
        if len(data) > 5 * 1024 * 1024: raise ValueError('API response exceeds 5 MB')
        return json.loads(data) if data else None


def validate_url(url):
    parsed = urllib.parse.urlparse(url)
    if parsed.username or parsed.password or parsed.query or parsed.fragment: raise ValueError('Use a base URL without credentials, query or fragment')
    if parsed.scheme != 'https' and not (parsed.scheme == 'http' and parsed.hostname in ('localhost', '127.0.0.1')):
        raise ValueError('HTTPS is required except for localhost development')
    return url.rstrip('/')


def load_map(name):
    """An optional JSON file of exact source values to plant codes, e.g. {"Clinker Imports FZE": "SUP-0007"}."""
    if not os.environ.get(name): return {}
    data = json.loads(Path(os.environ[name]).read_text())
    if not isinstance(data, dict): raise ValueError(f'{name} must contain a JSON object')
    return {str(k): str(v) for k, v in data.items()}


ALIASES = {'TicketNo': 'ticket_no', 'GhTruckNo': 'gh_truck_no', 'Gross': 'gross', 'Tare': 'tare', 'Net': 'net', 'Date': 'date', 'Status': 'status'}


class Bridge:
    def __init__(self):
        self.upstream = validate_url(required('WB_API_URL'))
        self.platform = validate_url(required('FINANCE_API_URL'))
        self.token_url = required('OIDC_TOKEN_URL')
        validate_url(self.token_url)
        self.source = required('WB_SOURCE')
        self.scale = scale_id(os.environ.get('WB_SCALE_ID'))
        self.key = required('WB_API_KEY')
        self.client = required('OIDC_CLIENT_ID')
        self.secret = required('OIDC_CLIENT_SECRET')
        self.unit = os.environ.get('WB_WEIGHT_UNIT', 'KG').upper()
        if self.unit not in ('KG', 'TONNE'): raise ValueError('WB_WEIGHT_UNIT must be KG or TONNE')
        self.token = None

    def authenticate(self):
        body = urllib.parse.urlencode({'grant_type': 'client_credentials', 'client_id': self.client, 'client_secret': self.secret}).encode()
        self.token = request(self.token_url, {'Content-Type': 'application/x-www-form-urlencoded'}, body)['access_token']

    # ------------------------------------------------------------------ source ticket -> plant ticket

    def normalise(self, raw):
        ticket = dict(raw)
        for old, new in ALIASES.items():
            if old in ticket:
                if new in ticket and ticket[new] != ticket[old]: raise ValueError('Conflicting ticket aliases')
                ticket[new] = ticket.pop(old)
        return ticket

    def kg(self, value):
        if value in (None, '', 0, '0'): return None
        try:
            number = Decimal(str(value)) * (1000 if self.unit == 'TONNE' else 1)
        except InvalidOperation as error:
            raise ValueError('Invalid weighing value') from error
        if not number.is_finite() or number <= 0: raise ValueError('Invalid weighing value')
        if number == number.to_integral_value(): return str(int(number))
        if number.quantize(Decimal('0.1')) != number: raise ValueError('Weights are recorded to 0.1 kg')
        return format(number, 'f')

    def tickets(self, raw, slips, suppliers, materials):
        """The source ticket as the plant system takes it: [(path, payload)], empty for a non-material visit."""
        t = self.normalise(raw)
        movement = t.get(os.environ.get('WB_MOVEMENT_FIELD', 'movement_type')) or os.environ.get('WB_DEFAULT_MOVEMENT')
        if movement not in MOVEMENTS:
            raise ValueError('Source movement must be explicitly classified; never guess from gate direction')
        if movement == 'NON_MATERIAL':
            return []  # a visitor or service vehicle: the gate records it, nothing is weighed into stock or billed
        if t.get('deleted_at') or t.get('voided_at') or t.get('is_voided') or t.get('corrects_ticket_no') \
                or str(t.get('review_status', '')).lower() == 'rejected':
            raise ValueError('Withdrawn or correction-linked source ticket requires operator review')
        number = t.get('ticket_no')
        reg = t.get('gh_truck_no')
        if not number or not reg: raise ValueError('A stable source ticket number and the registration are required')
        if str(t.get('manual', t.get('is_manual', ''))).lower() in ('true', 'yes', '1') or str(t.get('capture_method', 'SCALE')).upper() == 'MANUAL':
            raise ValueError('Typed at the indicator: log it in Manual entry, where the supervisor reviews it')
        gross, tare = self.kg(t.get('gross')), self.kg(t.get('tare'))
        if gross is None and tare is None: return []  # nothing weighed yet
        status = str(t.get('status') or 'Pending').capitalize()
        payload = {'ticketNo': str(number), 'date': t.get('date') or t.get('first_weighed_at'), 'vehicleReg': str(reg),
                   'operation': 'DISPATCH' if movement == 'CEMENT_DISPATCH' else 'RECEIPT', 'gross': gross, 'tare': tare,
                   'status': status if status in ('Pending', 'Exited', 'Flagged') else 'Pending',
                   'driver': t.get('driver'), 'driverPhone': t.get('driver_phone'), 'trailerNo': t.get('trailer_no'),
                   'scaleName': t.get('scale_name') or self.source, 'operator': t.get('operator')}
        if movement == 'CEMENT_DISPATCH':
            payload['loadingSlipRef'] = slips.get(str(number), t.get(os.environ.get('WB_SLIP_FIELD', 'loading_slip_ref')))
        elif movement == 'SUPPLIER_RECEIPT':
            payload.update({'supplierCode': suppliers.get(str(t.get('supplier')), t.get('supplier_code')),
                            'itemCode': materials.get(str(t.get('raw_material')), t.get('item_code')), 'material': t.get('raw_material'),
                            'waybillNo': t.get('supplier_waybill_ref'), 'waybillKg': self.kg(t.get('supplier_net'))})
        else:
            payload['appointmentNo'] = t.get('appointment_no')
        return [(paths(getattr(self, 'scale', None))[0], {k: v for k, v in payload.items() if v is not None})]

    # ------------------------------------------------------------------ delivery

    @staticmethod
    def delivery_key(payload):
        """Exact retries share a key; status and mapping updates are independent ticket revisions."""
        body = json.dumps(payload, sort_keys=True, separators=(',', ':'))
        return f"{payload.get('ticketNo')}:{hashlib.sha256(body.encode()).hexdigest()}"

    def send(self, payload, path=TICKETS):
        url = self.platform + path
        headers = {'Authorization': f'Bearer {self.token}', 'Content-Type': 'application/json', 'Idempotency-Key': self.delivery_key(payload), 'X-Weighbridge-Source': self.source}
        for attempt in range(5):
            try:
                headers['Authorization'] = f'Bearer {self.token}'
                return request(url, headers, json.dumps(payload).encode())
            except urllib.error.HTTPError as error:
                if error.code == 401 and attempt == 0: self.authenticate(); continue
                if error.code in (429, 502, 503, 504) and attempt < 4:
                    try: delay = min(60, max(1, int(error.headers.get('Retry-After', '5'))))
                    except ValueError: delay = 5
                    time.sleep(delay); continue
                if error.code in (400, 404, 409, 422):
                    raise Refused(self.reason(error)) from error
                raise

    @staticmethod
    def reason(error):
        try:
            problem = getattr(error, 'problem', {})
        except (ValueError, OSError, AttributeError):
            problem = {}
        return f"{problem.get('code') or error.code}: {problem.get('detail') or problem.get('title') or 'refused by the plant system'}"[:500]

    def scan(self):
        queue = Outbox(os.environ.get('WB_OUTBOX', '.local/weighbridge-outbox.sqlite3'))
        failures = 0
        source_reachable = False
        scan_errors = 0
        try:
            try:
                failures = self.scan_to_queue(queue)
                scan_errors = failures
                source_reachable = True
            except (ValueError, InvalidOperation, KeyError, urllib.error.URLError):
                failures += 1
                scan_errors = failures
                print(json.dumps({'error': 'Source scan failed; already queued tickets remain deliverable.'}), flush=True)
            try:
                self.authenticate()
                def deliver(path, payload):
                    self.send(payload, path)
                    time.sleep(max(0, float(os.environ.get('WB_POST_INTERVAL', '0.1'))))
                delivered = queue.drain(deliver, group=lambda payload: payload.get('ticketNo', ''))
                print(json.dumps({'delivered': delivered, 'parked': queue.parked}), flush=True)
                failures += queue.parked
            except (ValueError, InvalidOperation, urllib.error.URLError, KeyError):
                failures += 1
                print(json.dumps({'error': 'Delivery paused; the queue is kept. Check connectivity.'}), flush=True)
            try:
                self.heartbeat(queue, source_reachable, scan_errors)
            except (ValueError, KeyError, urllib.error.URLError):
                print(json.dumps({'error': 'Gateway heartbeat unavailable; retained tickets are unaffected.'}), flush=True)
            return failures
        finally:
            queue.close()

    def heartbeat(self, queue, source_reachable, scan_errors):
        pending, parked = queue.db.execute('SELECT count(*), count(held_reason) FROM deliveries').fetchone()
        scale = getattr(self, 'scale', None)
        body = {'sourceReachable': source_reachable, 'pending': pending, 'parked': parked, 'scanErrors': scan_errors}
        body.update({'agent': 'golden-bridge'} if scale else {'source': self.source})
        return request(self.platform + paths(scale)[1], {'Authorization': f'Bearer {self.token}', 'Content-Type': 'application/json'},
                       json.dumps(body).encode())

    def scan_to_queue(self, queue):
        slips = load_map('WB_SLIP_MAP')
        suppliers = load_map('WB_SUPPLIER_MAP')
        materials = load_map('WB_MATERIAL_MAP')
        page = 1; failures = 0; received = 0
        while True:
            data = request(f'{self.upstream}/api/tickets?' + urllib.parse.urlencode({'page': page, 'size': 100, 'sort': 'oldest'}), {'x-api-key': self.key})
            rows = data.get('data') if isinstance(data, dict) else None
            if not isinstance(rows, list): raise ValueError('Expected SmartPort {data,count,page,size} response')
            for raw in rows:
                try:
                    for path, payload in self.tickets(raw, slips, suppliers, materials): queue.put(path, payload)
                    received += 1
                except (ValueError, InvalidOperation, KeyError) as error:
                    failures += 1
                    print(json.dumps({'ticket': str(raw.get('ticket_no') or raw.get('TicketNo') or '?'), 'notSent': str(error)}), flush=True)
            if not rows or page * 100 >= int(data['count']): break
            page += 1
            if page > 10000: raise ValueError('Scan exceeded 1,000,000 records; configure a bounded source feed')
        print(json.dumps({'received': received, 'notSent': failures}), flush=True)
        return failures


def main():
    bridge = Bridge(); interval = max(10, int(os.environ.get('WB_POLL_SECONDS', '30')))
    while True:
        try: failures = bridge.scan()
        except (ValueError, KeyError, urllib.error.URLError):
            failures = 1
            print('Bridge scan failed; check connectivity and configuration. Credentials are never printed.', flush=True)
        if os.environ.get('WB_ONCE') == 'true': return 1 if failures else 0
        time.sleep(interval)


if __name__ == '__main__':
    try: raise SystemExit(main())
    except ValueError as error: raise SystemExit(str(error))
