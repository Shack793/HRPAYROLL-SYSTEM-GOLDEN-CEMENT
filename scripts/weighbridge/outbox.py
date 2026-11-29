"""Crash-safe local delivery queue. No record is evicted on delivery failure."""
import hashlib
import json
import os
import sqlite3
from pathlib import Path


class Outbox:
    def __init__(self, filename):
        path = Path(filename).expanduser()
        path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
        self.db = sqlite3.connect(path, timeout=30)
        os.chmod(path, 0o600)
        self.db.execute('PRAGMA journal_mode=WAL')
        self.db.execute('PRAGMA synchronous=FULL')
        self.db.execute('CREATE TABLE IF NOT EXISTS deliveries (id INTEGER PRIMARY KEY, fingerprint TEXT UNIQUE NOT NULL, path TEXT NOT NULL, payload TEXT NOT NULL)')
        columns = {r[1] for r in self.db.execute('PRAGMA table_info(deliveries)')}
        if 'held_reason' not in columns: self.db.execute('ALTER TABLE deliveries ADD COLUMN held_reason TEXT')
        self.db.execute('CREATE TABLE IF NOT EXISTS queue_actions (id INTEGER PRIMARY KEY, delivery_id INTEGER NOT NULL, action TEXT NOT NULL, reason TEXT NOT NULL, at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)')
        self.db.commit()

    def put(self, path, payload):
        body = json.dumps(payload, sort_keys=True, separators=(',', ':'))
        key = hashlib.sha256((path + '\n' + body).encode()).hexdigest()
        with self.db:
            if self.db.execute('SELECT 1 FROM deliveries WHERE fingerprint=?', (key,)).fetchone(): return
            if self.db.execute('SELECT count(*) FROM deliveries').fetchone()[0] >= 100000:
                raise ValueError('Outbox full; no records were discarded. Restore delivery or commission additional storage.')
            self.db.execute('INSERT INTO deliveries(fingerprint,path,payload) VALUES(?,?,?)', (key, path, body))

    def drain(self, sender):
        delivered = 0
        while True:
            row = self.db.execute('SELECT id,path,payload FROM deliveries WHERE held_reason IS NULL ORDER BY id LIMIT 1').fetchone()
            if row is None: return delivered
            # Stop on a failed head record to preserve event order. It stays for operator review/retry.
            try:
                sender(row[1], json.loads(row[2]))
            except Exception:
                print(json.dumps({'outboxBlockedId':row[0], 'action':'Inspect retained record locally; resolve or explicitly hold after review.'}), flush=True)
                raise
            with self.db: self.db.execute('DELETE FROM deliveries WHERE id=?', (row[0],))
            delivered += 1

    def hold(self, identity, reason):
        if not reason or not reason.strip(): raise ValueError('A recorded review reason is required')
        with self.db:
            if not self.db.execute('SELECT id FROM deliveries WHERE id=?', (identity,)).fetchone(): raise ValueError('Unknown queue record')
            self.db.execute('UPDATE deliveries SET held_reason=? WHERE id=?', (reason, identity))
            self.db.execute('INSERT INTO queue_actions(delivery_id,action,reason) VALUES(?,?,?)', (identity, 'HOLD', reason))

    def retry(self, identity):
        with self.db:
            if not self.db.execute('SELECT id FROM deliveries WHERE id=?', (identity,)).fetchone(): raise ValueError('Unknown queue record')
            self.db.execute('UPDATE deliveries SET held_reason=NULL WHERE id=?', (identity,))
            self.db.execute('INSERT INTO queue_actions(delivery_id,action,reason) VALUES(?,?,?)', (identity, 'RETRY', 'Operator restored delivery'))

    def close(self): self.db.close()


if __name__ == '__main__':
    import argparse
    parser = argparse.ArgumentParser(description='Inspect or hold retained deliveries. Stop the bridge before changing queue state; never delete the database.')
    parser.add_argument('--file', required=True)
    parser.add_argument('--hold', type=int)
    parser.add_argument('--reason')
    parser.add_argument('--retry', type=int)
    args = parser.parse_args()
    queue = Outbox(args.file)
    try:
        if args.hold is not None: queue.hold(args.hold, args.reason)
        if args.retry is not None: queue.retry(args.retry)
        for identity, path, reason in queue.db.execute('SELECT id,path,held_reason FROM deliveries ORDER BY id LIMIT 100'):
            print(json.dumps({'id':identity,'path':path,'heldReason':reason}))
    finally:
        queue.close()
