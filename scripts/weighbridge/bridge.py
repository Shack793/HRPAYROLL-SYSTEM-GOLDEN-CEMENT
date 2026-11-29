#!/usr/bin/env python3
"""Poll the supplied SmartPort ticket API and deliver records to Golden Cement's durable inbox.
No remote credentials are embedded. Failed records are retried on subsequent full scans.
"""
import json, os, time, urllib.request, urllib.parse, urllib.error
from decimal import Decimal, InvalidOperation
from pathlib import Path
import sys
sys.path.insert(0, str(Path(__file__).parent))
from outbox import Outbox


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
        error.close()
        raise
    with response:
        data = response.read(5 * 1024 * 1024 + 1)
        if len(data) > 5 * 1024 * 1024: raise ValueError('API response exceeds 5 MB')
        return json.loads(data)


def validate_url(url):
    parsed = urllib.parse.urlparse(url)
    if parsed.username or parsed.password or parsed.query or parsed.fragment: raise ValueError('Use a base URL without credentials, query or fragment')
    if parsed.scheme != 'https' and not (parsed.scheme == 'http' and parsed.hostname in ('localhost', '127.0.0.1')):
        raise ValueError('HTTPS is required except for localhost development')
    return url.rstrip('/')


class Bridge:
    def __init__(self):
        self.upstream = validate_url(required('WB_API_URL'))
        self.platform = validate_url(required('FINANCE_API_URL'))
        self.token_url = required('OIDC_TOKEN_URL')
        validate_url(self.token_url)
        self.source = required('WB_SOURCE')
        self.key = required('WB_API_KEY')
        self.client = required('OIDC_CLIENT_ID')
        self.secret = required('OIDC_CLIENT_SECRET')
        self.unit = os.environ.get('WB_WEIGHT_UNIT', 'KG').upper()
        if self.unit not in ('KG','TONNE'): raise ValueError('WB_WEIGHT_UNIT must be KG or TONNE')
        self.token = None

    def authenticate(self):
        body = urllib.parse.urlencode({'grant_type':'client_credentials','client_id':self.client,'client_secret':self.secret}).encode()
        self.token = request(self.token_url, {'Content-Type':'application/x-www-form-urlencoded'}, body)['access_token']

    def envelope(self, raw, mappings):
        ticket = dict(raw)
        aliases = {'TicketNo':'ticket_no','GhTruckNo':'gh_truck_no','Gross':'gross','Tare':'tare','Net':'net','Date':'date','Status':'status'}
        for old, new in aliases.items():
            if old in ticket:
                if new in ticket and ticket[new] != ticket[old]: raise ValueError('Conflicting ticket aliases')
                ticket[new] = ticket.pop(old)
        for field in ('gross','tare','net'):
            value = ticket.get(field)
            if value in (None, ''): ticket[field] = None; continue
            try:
                number = Decimal(str(value))
                if not number.is_finite(): raise ValueError('Non-finite weighing value')
                ticket[field] = str(number * (1000 if self.unit == 'TONNE' else 1))
            except InvalidOperation as error: raise ValueError('Invalid weighing value') from error
        movement = ticket.get(os.environ.get('WB_MOVEMENT_FIELD', 'movement_type')) or os.environ.get('WB_DEFAULT_MOVEMENT')
        if movement != 'CEMENT_DISPATCH': raise ValueError('Cement envelope requires explicit CEMENT_DISPATCH classification')
        ticket['movement_type'] = movement
        tare = Decimal(ticket.get('tare') or '0'); gross = Decimal(ticket.get('gross') or '0')
        ref = mappings.get(str(ticket.get('ticket_no')), ticket.get(os.environ.get('WB_SLIP_FIELD','loading_slip_ref')))
        return {'phase':'COMPLETED' if gross > tare > 0 else 'WEIGHED_IN','loadingSlipRef':ref,'ticket':ticket}

    def send(self, envelope, path=None):
        url = f'{self.platform}/api/v1/integration/weighbridge/{urllib.parse.quote(self.source, safe="")}/tickets' if path is None else self.platform + path
        for attempt in range(5):
            try:
                return request(url, {'Authorization':f'Bearer {self.token}','Content-Type':'application/json'}, json.dumps(envelope).encode())
            except urllib.error.HTTPError as error:
                if error.code == 401 and attempt == 0: self.authenticate(); continue
                if error.code in (429, 502, 503, 504) and attempt < 4:
                    try: delay = min(60, max(1, int(error.headers.get('Retry-After', '5'))))
                    except ValueError: delay = 5
                    time.sleep(delay); continue
                raise

    def deliveries(self, raw, mappings):
        movement = raw.get(os.environ.get('WB_MOVEMENT_FIELD', 'movement_type')) or os.environ.get('WB_DEFAULT_MOVEMENT')
        base = '/api/v1/integration/weighbridge/' + urllib.parse.quote(self.source, safe='')
        if movement == 'CEMENT_DISPATCH':
            return [(base + '/tickets', self.envelope(raw, mappings))]
        if movement not in ('SUPPLIER_RECEIPT', 'COMPANY_COLLECTION', 'NON_MATERIAL'):
            raise ValueError('Source movement must be explicitly classified; never guess from gate direction')
        if raw.get('deleted_at') or raw.get('voided_at') or raw.get('is_voided') or raw.get('corrects_ticket_no') or str(raw.get('status', '')).lower() == 'flagged' or str(raw.get('review_status', '')).lower() == 'rejected':
            raise ValueError('Flagged, withdrawn or correction-linked source trip requires operator review; no automatic stock receipt')
        number = raw.get('ticket_no') or raw.get('TicketNo')
        if not number: raise ValueError('A stable source ticket number is required')
        trip = {'tripNo':str(number), 'movement':movement, 'vehicle':raw.get('gh_truck_no') or raw.get('GhTruckNo'),
                'material':raw.get('raw_material'), 'counterparty':raw.get('supplier'), 'purpose':raw.get('purpose'), 'supplierWaybillRef':raw.get('supplier_waybill_ref'),
                'supplierNetKg':str(Decimal(str(raw['supplier_net'])) * (1000 if self.unit == 'TONNE' else 1)) if raw.get('supplier_net') not in (None, '') else None}
        trip['metadata'] = {key:str(raw[key]) for key in ('driver','driver_phone','trailer_no','photo_url','indicator_id','calibration_ref') if raw.get(key) not in (None,'')}
        result = [(base + '/trips', trip)]
        if movement == 'NON_MATERIAL': return result
        fields = ('gross', 'tare') if movement == 'SUPPLIER_RECEIPT' else ('tare', 'gross')
        for index, field in enumerate(fields):
            value = raw.get(field, raw.get(field.title()))
            if value in (None, '', 0, '0'): continue
            number_kg = Decimal(str(value)) * (1000 if self.unit == 'TONNE' else 1)
            if not number_kg.is_finite() or number_kg <= 0: raise ValueError('Invalid weight')
            prefix = 'first' if index == 0 else 'second'
            at, operator = raw.get(prefix + '_weighed_at'), raw.get(prefix + '_operator')
            method = 'MANUAL' if str(raw.get('is_manual', raw.get('manual',''))).lower() in ('true','yes','1') else raw.get('capture_method')
            if not at or not operator or method not in ('SCALE', 'MANUAL'):
                raise ValueError('Trip feed requires actual per-weighing time, operator and capture_method')
            event = {'eventKey':str(number) + '-' + prefix, 'type':'FIRST_WEIGHT' if index == 0 else 'SECOND_WEIGHT',
                     'weightKg':str(number_kg), 'at':at, 'operator':operator, 'captureMethod':method, 'evidenceRef':str(number)}
            result.append((base + '/trips/' + urllib.parse.quote(str(number), safe='') + '/events', event))
        return result

    def scan(self):
        queue = Outbox(os.environ.get('WB_OUTBOX', '.local/weighbridge-outbox.sqlite3'))
        failures = 0
        try:
            try:
                failures = self.scan_to_queue(queue)
            except (ValueError, InvalidOperation, KeyError, urllib.error.URLError):
                failures += 1
                print(json.dumps({'error':'Source scan failed; already queued records remain deliverable.'}), flush=True)
            try:
                self.authenticate()
                def deliver(path, payload):
                    self.send(payload, path)
                    time.sleep(max(0, float(os.environ.get('WB_POST_INTERVAL', '0.1'))))
                delivered = queue.drain(deliver)
                print(json.dumps({'outboxDelivered':delivered}), flush=True)
            except (ValueError, InvalidOperation, urllib.error.URLError, KeyError):
                failures += 1
                print(json.dumps({'error':'Delivery paused; persistent outbox retained. Check source event conflicts and connectivity.'}), flush=True)
            return failures
        finally:
            queue.close()

    def scan_to_queue(self, queue):
        mappings = json.loads(Path(os.environ['WB_SLIP_MAP']).read_text()) if os.environ.get('WB_SLIP_MAP') else {}
        if not isinstance(mappings, dict): raise ValueError('WB_SLIP_MAP must contain a ticket-to-loading-slip object')
        page = 1; failures = 0; received = 0
        while True:
            data = request(f'{self.upstream}/api/tickets?'+urllib.parse.urlencode({'page':page,'size':100,'sort':'oldest'}), {'x-api-key':self.key})
            rows = data.get('data')
            if not isinstance(rows, list): raise ValueError('Expected SmartPort {data,count,page,size} response')
            for raw in rows:
                try:
                    for path, payload in self.deliveries(raw, mappings): queue.put(path, payload)
                    received += 1
                except (ValueError, InvalidOperation, urllib.error.URLError, KeyError):
                    failures += 1
                    print(json.dumps({'error':'Ticket delivery failed; retained at source and retried next scan'}), flush=True)
            if not rows or page * 100 >= int(data['count']): break
            page += 1
            if page > 10000: raise ValueError('Scan exceeded 1,000,000 records; configure a bounded source feed')
        print(json.dumps({'received':received,'failed':failures}), flush=True)
        return failures


def main():
    bridge = Bridge(); interval = max(10,int(os.environ.get('WB_POLL_SECONDS','30')))
    while True:
        try: failures = bridge.scan()
        except (ValueError,KeyError,urllib.error.URLError):
            failures = 1
            print('Bridge scan failed; check connectivity and configuration. Credentials are never printed.', flush=True)
        if os.environ.get('WB_ONCE') == 'true': return 1 if failures else 0
        time.sleep(interval)

if __name__ == '__main__':
    try: raise SystemExit(main())
    except ValueError as error: raise SystemExit(str(error))
