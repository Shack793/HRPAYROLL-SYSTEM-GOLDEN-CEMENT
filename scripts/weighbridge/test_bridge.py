import importlib.util
import unittest
from unittest.mock import patch
from pathlib import Path
spec = importlib.util.spec_from_file_location('bridge', Path(__file__).with_name('bridge.py'))
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)

T1, T2 = '2026-12-01T08:00:00Z', '2026-12-01T09:10:00Z'


def bridge(unit='KG'):
    b = object.__new__(module.Bridge); b.unit = unit; b.source = 'tsopoli'
    return b


class TicketTests(unittest.TestCase):
    def test_cement_ticket_goes_whole_under_the_softwares_number_against_its_slip(self):
        raw = {'TicketNo': 'WB-1', 'GhTruckNo': 'GR 4521-22', 'Tare': 15000, 'Gross': 45000, 'movement_type': 'CEMENT_DISPATCH',
               'Date': T1, 'Status': 'Exited', 'driver': 'Kofi'}
        [(path, t)] = bridge().tickets(raw, {'WB-1': 'LS-2026-000147'}, {}, {})
        self.assertEqual(path, module.TICKETS)
        self.assertEqual(t, {'ticketNo': 'WB-1', 'date': T1, 'vehicleReg': 'GR 4521-22', 'operation': 'DISPATCH', 'gross': '45000', 'tare': '15000',
                             'status': 'Exited', 'driver': 'Kofi', 'scaleName': 'tsopoli', 'loadingSlipRef': 'LS-2026-000147'})
        self.assertEqual(module.Bridge.delivery_key(t), module.Bridge.delivery_key(dict(reversed(list(t.items())))))

    def test_a_truck_weighed_once_goes_with_its_one_weight_and_again_with_both(self):
        raw = {'ticket_no': 'WB-2', 'gh_truck_no': 'GR 1', 'tare': 15000, 'gross': None, 'movement_type': 'CEMENT_DISPATCH', 'loading_slip_ref': 'LS-9'}
        [(_, first)] = bridge().tickets(raw, {}, {}, {})
        self.assertNotIn('gross', first); self.assertEqual(first['loadingSlipRef'], 'LS-9')
        [(_, second)] = bridge().tickets(dict(raw, gross=45000), {}, {}, {})
        self.assertNotEqual(module.Bridge.delivery_key(first), module.Bridge.delivery_key(second))
        self.assertEqual(bridge().tickets({'ticket_no': 'WB-3', 'gh_truck_no': 'GR 1', 'movement_type': 'CEMENT_DISPATCH'}, {}, {}, {}), [], 'nothing weighed yet')

    def test_a_scale_pc_sends_to_its_own_scale(self):
        raw = {'TicketNo': '1001', 'GhTruckNo': 'GR 4521-22', 'Tare': 15000, 'movement_type': 'CEMENT_DISPATCH'}
        b = bridge(); b.scale = 'exit'
        [(path, t)] = b.tickets(raw, {}, {}, {})
        self.assertEqual(path, '/api/v1/integration/scales/exit/tickets')
        self.assertEqual(t['ticketNo'], '1001')
        self.assertEqual(module.paths(None), (module.TICKETS, module.HEARTBEAT))
        self.assertEqual(module.paths('entry')[1], '/api/v1/integration/scales/entry/heartbeat')
        self.assertEqual(module.scale_id(' Entry '), 'entry')
        self.assertIsNone(module.scale_id(''))
        for bad in ['entry-1', '1entry', 'en try', 'x' * 16]:
            with self.assertRaises(ValueError):
                module.scale_id(bad)

    def test_supplier_and_company_receipts_carry_what_the_plant_needs(self):
        raw = {'ticket_no': 'RAW-1', 'gh_truck_no': 'GC 1', 'raw_material': 'Clinker', 'supplier': 'Clinker Imports FZE', 'tare': 14000,
               'gross': 44200, 'supplier_net': '30.1', 'supplier_waybill_ref': 'CI-1'}
        [(_, supplier)] = bridge('KG').tickets(dict(raw, movement_type='SUPPLIER_RECEIPT'), {}, {'Clinker Imports FZE': 'SUP-7'}, {'Clinker': 'CLINKER'})
        self.assertEqual((supplier['operation'], supplier['supplierCode'], supplier['itemCode'], supplier['waybillNo']), ('RECEIPT', 'SUP-7', 'CLINKER', 'CI-1'))
        [(_, company)] = bridge().tickets(dict(raw, movement_type='COMPANY_COLLECTION', appointment_no='APT-1'), {}, {}, {})
        self.assertEqual((company['operation'], company['appointmentNo']), ('RECEIPT', 'APT-1'))
        self.assertNotIn('supplierCode', company)

    def test_tonnes_are_converted_and_never_written_in_scientific_notation(self):
        [(_, t)] = bridge('TONNE').tickets({'ticket_no': '1', 'gh_truck_no': 'GR 1', 'tare': '15', 'gross': '45.25', 'movement_type': 'CEMENT_DISPATCH'}, {}, {}, {})
        self.assertEqual((t['tare'], t['gross']), ('15000', '45250'))
        with self.assertRaises(ValueError):
            bridge().tickets({'ticket_no': '1', 'gh_truck_no': 'GR 1', 'tare': '15000.05', 'movement_type': 'CEMENT_DISPATCH'}, {}, {}, {})

    def test_typed_unclassified_and_withdrawn_tickets_are_not_sent(self):
        base = {'ticket_no': '1', 'gh_truck_no': 'GR 1', 'tare': 15000}
        for raw in [dict(base, movement_type='CEMENT_DISPATCH', manual='Yes'), dict(base, movement_type='CEMENT_DISPATCH', capture_method='MANUAL'),
                    dict(base), dict(base, movement_type='CEMENT_DISPATCH', is_voided=True), {'ticket_no': '1', 'tare': 1, 'movement_type': 'CEMENT_DISPATCH'},
                    {'TicketNo': '1', 'ticket_no': '2'}, dict(base, movement_type='CEMENT_DISPATCH', tare='NaN')]:
            with patch.dict(module.os.environ, {}, clear=True), self.assertRaises(ValueError):
                bridge().tickets(raw, {}, {}, {})
        self.assertEqual(bridge().tickets(dict(base, movement_type='NON_MATERIAL'), {}, {}, {}), [])

    def test_remote_plain_http_and_embedded_credentials_rejected(self):
        for url in ['http://example.com', 'https://user:pass@example.com', 'https://example.com?apiKey=secret']:
            with self.assertRaises(ValueError): module.validate_url(url)
        self.assertEqual(module.validate_url('http://localhost:8080/'), 'http://localhost:8080')


class RevisionTests(unittest.TestCase):
    def test_status_and_mapping_changes_get_new_keys_without_resending_exact_retries(self):
        payload = {'ticketNo': 'WB-REVISION', 'gross': '45000', 'tare': '15000', 'status': 'Pending'}
        key = module.Bridge.delivery_key(payload)
        self.assertEqual(key, module.Bridge.delivery_key(dict(payload)))
        self.assertNotEqual(key, module.Bridge.delivery_key({**payload, 'status': 'Exited'}))
        self.assertNotEqual(key, module.Bridge.delivery_key({**payload, 'loadingSlipRef': 'LS-1'}))
        self.assertLessEqual(len(key), 200)


class QueueTests(unittest.TestCase):  # noqa: the queue itself is generic
    def test_queue_survives_an_outage_and_a_restart_without_losing_or_repeating(self):
        import tempfile
        with tempfile.TemporaryDirectory() as directory:
            filename = str(Path(directory) / 'outbox.sqlite3')
            queue = module.Outbox(filename); queue.put('/w', {'clientRef': 'a:1:first'}); queue.put('/w', {'clientRef': 'a:1:second'}); queue.put('/w', {'clientRef': 'a:1:first'})
            def offline(path, payload): raise OSError('offline')
            with self.assertRaises(OSError): queue.drain(offline)
            queue.close()
            queue = module.Outbox(filename); sent = []
            self.assertEqual(queue.drain(lambda path, payload: sent.append(payload['clientRef'])), 2)
            self.assertEqual(sent, ['a:1:first', 'a:1:second']); queue.close()

    def test_a_refused_weighing_parks_its_truck_while_others_flow_and_retry_resumes_it(self):
        import tempfile, contextlib, io
        with tempfile.TemporaryDirectory() as directory, contextlib.redirect_stdout(io.StringIO()):
            queue = module.Outbox(str(Path(directory) / 'queue.sqlite3'))
            for ref in ['t:A:first', 't:B:first', 't:A:second', 't:B:second']: queue.put('/w', {'clientRef': ref})
            sent = []
            def sender(path, payload):
                if payload['clientRef'] == 't:A:first' and 'A' not in released: raise module.Refused('NOT_CLEARED: not sent for loading')
                sent.append(payload['clientRef'])
            released = set(); group = lambda p: p['clientRef'].rsplit(':', 1)[0]
            self.assertEqual(queue.drain(sender, group=group), 2); self.assertEqual(queue.parked, 1)
            self.assertEqual(sent, ['t:B:first', 't:B:second'])
            self.assertEqual(queue.drain(sender, group=group), 0, 'A waits behind its parked first weighing')
            released.add('A'); queue.retry(queue.db.execute('SELECT id FROM deliveries WHERE held_reason IS NOT NULL').fetchone()[0])
            self.assertEqual(queue.drain(sender, group=group), 2)
            self.assertEqual(sent, ['t:B:first', 't:B:second', 't:A:first', 't:A:second']); queue.close()


class TransportTests(unittest.TestCase):
    def test_scan_sends_each_ticket_once_with_its_idempotency_key_and_refreshes_the_token(self):
        import threading, http.server, io, contextlib, json, tempfile
        received = []; tokens = []; heartbeats = []
        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self, *args): pass
            def reply(self, code, data):
                body = json.dumps(data).encode(); self.send_response(code); self.send_header('Content-Type', 'application/json'); self.end_headers(); self.wfile.write(body)
            def do_GET(self):
                number = 'WB2' if 'page=2' in self.path else 'WB1'
                self.reply(200, {'data': [{'ticket_no': number, 'gh_truck_no': 'GR 1', 'tare': 15000, 'gross': 45000, 'movement_type': 'CEMENT_DISPATCH',
                                           'loading_slip_ref': 'LS-' + number, 'date': T1}],
                                 'count': 101, 'page': 1, 'size': 100})
            def do_POST(self):
                body = self.rfile.read(int(self.headers['Content-Length']))
                if self.path == '/token': tokens.append(1); self.reply(200, {'access_token': f'token-{len(tokens)}'}); return
                if self.headers.get('Authorization') == 'Bearer token-1': self.reply(401, {}); return
                payload = json.loads(body)
                if self.path.endswith('/heartbeat'):
                    heartbeats.append(payload); self.reply(204, {}); return
                if payload['ticketNo'] == 'WB2':
                    self.reply(422, {'code': 'NOT_CLEARED', 'detail': 'Not yet sent for loading by the sales officer.'}); return
                received.append((self.path, self.headers['Idempotency-Key'], payload)); self.reply(200, {'ticketNo': 'WB-2026-1'})
        server = http.server.ThreadingHTTPServer(('127.0.0.1', 0), Handler)
        thread = threading.Thread(target=server.serve_forever, daemon=True); thread.start()
        tempdir = tempfile.mkdtemp(); self.addCleanup(__import__('shutil').rmtree, tempdir)
        try:
            base = f'http://127.0.0.1:{server.server_port}'
            settings = {'WB_API_URL': base, 'FINANCE_API_URL': base, 'OIDC_TOKEN_URL': base + '/token', 'WB_API_KEY': 'test-key', 'WB_SOURCE': 'tsopoli',
                        'OIDC_CLIENT_ID': 'test-client', 'OIDC_CLIENT_SECRET': 'test-secret', 'WB_POST_INTERVAL': '0', 'WB_OUTBOX': str(Path(tempdir) / 'queue.sqlite3')}
            out = io.StringIO()
            with patch.dict(module.os.environ, settings), contextlib.redirect_stdout(out):
                b = module.Bridge(); self.assertEqual(b.scan(), 1, 'one ticket parked')
                self.assertEqual(b.scan(), 0, 'nothing sent twice; the parked truck stays parked')
            self.assertEqual([(p, k) for p, k, _ in received], [(module.TICKETS, module.Bridge.delivery_key(received[0][2]))])
            self.assertEqual(received[0][2]['loadingSlipRef'], 'LS-WB1')
            self.assertIn('NOT_CLEARED', out.getvalue())
            self.assertEqual(len(heartbeats), 2)
            self.assertEqual(heartbeats[-1], {'source': 'tsopoli', 'sourceReachable': True, 'pending': 1, 'parked': 1, 'scanErrors': 0})
        finally: server.shutdown(); server.server_close(); thread.join()

    def test_source_outage_does_not_prevent_queued_delivery(self):
        import tempfile, contextlib, io
        b = bridge()
        with tempfile.TemporaryDirectory() as directory, patch.dict(module.os.environ, {'WB_OUTBOX': str(Path(directory) / 'queue.sqlite3')}):
            queue = module.Outbox(module.os.environ['WB_OUTBOX']); queue.put(module.TICKETS, {'ticketNo': 'TSP1', 'tare': '15000'}); queue.close()
            with patch.object(b, 'scan_to_queue', side_effect=ValueError('source offline')), patch.object(b, 'authenticate'), patch.object(b, 'send') as send, \
                    patch.object(module.time, 'sleep'), patch.object(b, 'heartbeat') as heartbeat, contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(b.scan(), 1); send.assert_called_once_with({'ticketNo': 'TSP1', 'tare': '15000'}, module.TICKETS)
                self.assertEqual(heartbeat.call_args.args[1:], (False, 1))


if __name__ == '__main__': unittest.main()
