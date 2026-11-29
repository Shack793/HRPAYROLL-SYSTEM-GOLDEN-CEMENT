import importlib.util
import unittest
from unittest.mock import patch
from pathlib import Path
spec = importlib.util.spec_from_file_location('bridge', Path(__file__).with_name('bridge.py'))
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)

class BridgeTests(unittest.TestCase):
    def setUp(self):
        self.bridge = object.__new__(module.Bridge); self.bridge.unit = 'KG'
        self.env = patch.dict(module.os.environ, {'WB_DEFAULT_MOVEMENT':'CEMENT_DISPATCH'})
        self.env.start(); self.addCleanup(self.env.stop)
    def test_aliases_and_completion(self):
        value = self.bridge.envelope({'TicketNo':'WB-1','Tare':15000,'Gross':45000,'Net':30000}, {'WB-1':'LS-1'})
        self.assertEqual(value['phase'], 'COMPLETED'); self.assertEqual(value['loadingSlipRef'], 'LS-1')
        self.assertEqual(value['ticket']['gross'], '45000')
    def test_partial_ticket_is_not_inferred_from_gate_status(self):
        self.assertEqual(self.bridge.envelope({'ticket_no':'1','status':'Exited','tare':15000,'gross':None}, {})['phase'],'WEIGHED_IN')
    def test_explicit_units_and_no_plate_guess(self):
        self.bridge.unit='TONNE'
        value=self.bridge.envelope({'ticket_no':'1','tare':'15','gross':'45','gh_truck_no':'GR-1'}, {})
        self.assertEqual(value['ticket']['gross'],'45000');self.assertIsNone(value['loadingSlipRef'])
    def test_non_finite_and_conflicting_aliases_rejected(self):
        for data in [{'tare':'NaN'},{'TicketNo':'1','ticket_no':'2'}]:
            with self.assertRaises(ValueError): self.bridge.envelope(data,{})
    def test_remote_plain_http_and_embedded_credentials_rejected(self):
        for url in ['http://example.com','https://user:pass@example.com','https://example.com?apiKey=secret']:
            with self.assertRaises(ValueError): module.validate_url(url)
        self.assertEqual(module.validate_url('http://localhost:8080/'),'http://localhost:8080')


class TransportTests(unittest.TestCase):
    def test_full_scan_pagination_envelopes_and_token_refresh(self):
        import threading, http.server, io, contextlib, json, tempfile
        deliveries=[]; tokens=[]
        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self,*args): pass
            def reply(self,code,data):
                body=json.dumps(data).encode();self.send_response(code);self.send_header('Content-Type','application/json');self.end_headers();self.wfile.write(body)
            def do_GET(self):
                number='WB2' if 'page=2' in self.path else 'WB1'
                self.reply(200,{'data':[{'ticket_no':number,'gh_truck_no':'GR1','tare':15000,'gross':45000,'net':30000}],'count':101,'page':1,'size':100})
            def do_POST(self):
                body=self.rfile.read(int(self.headers['Content-Length']))
                if self.path=='/token': tokens.append(1);self.reply(200,{'access_token':f'token-{len(tokens)}'});return
                if self.headers.get('Authorization')=='Bearer token-1':self.reply(401,{});return
                envelope=json.loads(body);deliveries.append(envelope)
                self.reply(202,{'ticketNo':envelope['ticket']['ticket_no'],'status':'UNMATCHED','duplicate':False})
        server=http.server.ThreadingHTTPServer(('127.0.0.1',0),Handler)
        thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
        tempdir=tempfile.mkdtemp()
        self.addCleanup(__import__("shutil").rmtree,tempdir)
        try:
            base=f'http://127.0.0.1:{server.server_port}'
            settings={'WB_API_URL':base,'FINANCE_API_URL':base,'OIDC_TOKEN_URL':base+'/token','WB_API_KEY':'test-key','WB_SOURCE':'test','OIDC_CLIENT_ID':'test-client','OIDC_CLIENT_SECRET':'test-secret','WB_POST_INTERVAL':'0','WB_DEFAULT_MOVEMENT':'CEMENT_DISPATCH','WB_OUTBOX':str(Path(tempdir)/'queue.sqlite3')}
            with patch.dict(module.os.environ,settings), contextlib.redirect_stdout(io.StringIO()):
                bridge=module.Bridge();self.assertEqual(bridge.scan(),0)
            self.assertEqual(len(tokens),2);self.assertEqual(len(deliveries),2)
            self.assertEqual(deliveries[0]['phase'],'COMPLETED');self.assertIsNone(deliveries[0]['loadingSlipRef'])
        finally:server.shutdown();server.server_close();thread.join()


class SiteRoutingTests(unittest.TestCase):
    def setUp(self):
        self.bridge=object.__new__(module.Bridge);self.bridge.unit='KG';self.bridge.source='tsopoli'
    def test_unknown_movement_fails_closed(self):
        with patch.dict(module.os.environ,{},clear=True):
            with self.assertRaises(ValueError): self.bridge.deliveries({'ticket_no':'WB-1','tare':14000,'gross':44000},{})
    def test_supplier_first_gross_and_company_first_tare(self):
        raw={'ticket_no':'RAW-1','gh_truck_no':'GC1','raw_material':'CLINKER','supplier':'Quarry','purpose':'Collect material',
             'tare':14000,'gross':44200,'first_weighed_at':'2026-11-29T08:00:00Z','second_weighed_at':'2026-11-29T09:00:00Z',
             'first_operator':'A','second_operator':'B','capture_method':'SCALE'}
        for movement,expected in [('SUPPLIER_RECEIPT','44200'),('COMPANY_COLLECTION','14000')]:
            deliveries=self.bridge.deliveries(dict(raw,movement_type=movement),{})
            self.assertEqual(len(deliveries),3);self.assertEqual(deliveries[1][1]['weightKg'],expected)
            self.assertTrue(deliveries[1][0].endswith('/RAW-1/events'));self.assertEqual(deliveries[2][1]['type'],'SECOND_WEIGHT')
    def test_trip_source_evidence_cannot_be_invented(self):
        with self.assertRaises(ValueError): self.bridge.deliveries({'ticket_no':'1','movement_type':'COMPANY_COLLECTION','tare':14000},{})
        with self.assertRaises(ValueError): self.bridge.deliveries({'ticket_no':'1','movement_type':'COMPANY_COLLECTION','is_voided':True},{})
    def test_persistent_queue_survives_failure_and_restart_without_eviction(self):
        import tempfile
        with tempfile.TemporaryDirectory() as directory:
            filename=str(Path(directory)/'outbox.sqlite3')
            queue=module.Outbox(filename);queue.put('/trips',{'tripNo':'1'});queue.put('/trips/1/events',{'eventKey':'1'});queue.put('/trips',{'tripNo':'1'})
            def fail(path,payload): raise ValueError('offline')
            with self.assertRaises(ValueError): queue.drain(fail)
            queue.close()
            queue=module.Outbox(filename);sent=[]
            self.assertEqual(queue.drain(lambda path,payload:sent.append(path)),2)
            self.assertEqual(sent,['/trips','/trips/1/events']);self.assertEqual(queue.drain(fail),0);queue.close()
    def test_hold_preserves_record_and_allows_other_deliveries_with_audited_retry(self):
        import tempfile
        with tempfile.TemporaryDirectory() as directory:
            queue=module.Outbox(str(Path(directory)/'queue.sqlite3'))
            queue.put('/bad',{'id':1});queue.put('/good',{'id':2})
            queue.hold(1,'Supervisor checking source correction')
            sent=[];self.assertEqual(queue.drain(lambda path,payload:sent.append(path)),1)
            self.assertEqual(sent,['/good']);queue.retry(1)
            self.assertEqual(queue.drain(lambda path,payload:sent.append(path)),1)
            self.assertEqual(sent,['/good','/bad']);self.assertEqual(queue.db.execute('SELECT count(*) FROM queue_actions').fetchone()[0],2);queue.close()
    def test_source_outage_does_not_prevent_queued_delivery(self):
        import tempfile, contextlib, io
        with tempfile.TemporaryDirectory() as directory, patch.dict(module.os.environ,{'WB_OUTBOX':str(Path(directory)/'queue.sqlite3')}):
            queue=module.Outbox(module.os.environ['WB_OUTBOX']);queue.put('/trips',{'tripNo':'1'});queue.close()
            with patch.object(self.bridge,'scan_to_queue',side_effect=ValueError('source offline')),patch.object(self.bridge,'authenticate'),patch.object(self.bridge,'send') as send,patch.object(module.time,'sleep'),contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(self.bridge.scan(),1);send.assert_called_once_with({'tripNo':'1'},'/trips')

if __name__=='__main__':unittest.main()
