"""Crash-safe local delivery queue. No record is evicted on delivery failure."""
import hashlib
import json
import os
import sqlite3
from pathlib import Path


class Refused(Exception):
    """The receiving system refused a record for a reason retrying won't fix (it needs a person), not an outage."""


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
        self.db.execute('CREATE TABLE IF NOT EXISTS delivered_fingerprints (fingerprint TEXT PRIMARY KEY, delivered_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)')
        self.db.commit()
        self.parked = 0

    def put(self, path, payload):
        body = json.dumps(payload, sort_keys=True, separators=(',', ':'))
        key = hashlib.sha256((path + '\n' + body).encode()).hexdigest()
        with self.db:
            if self.db.execute('SELECT 1 FROM delivered_fingerprints WHERE fingerprint=?', (key,)).fetchone(): return
            if self.db.execute('SELECT 1 FROM deliveries WHERE fingerprint=?', (key,)).fetchone(): return
            if self.db.execute('SELECT count(*) FROM deliveries').fetchone()[0] >= 100000:
                raise ValueError('Outbox full; no records were discarded. Restore delivery or commission additional storage.')
            self.db.execute('INSERT INTO deliveries(fingerprint,path,payload) VALUES(?,?,?)', (key, path, body))

    def drain(self, sender, group=None):
        """Sends queued records in order. An outage stops the drain (the record stays at the head). With {@code group},
        a record the receiver refuses is parked with the reason, and later records of the same group wait behind it,
        while other groups keep flowing; without it, a refusal stops the drain too."""
        delivered = 0
        self.parked = 0
        blocked = set()
        if group is not None:
            blocked = {group(json.loads(p)) for (p,) in self.db.execute('SELECT payload FROM deliveries WHERE held_reason IS NOT NULL')}
        last = 0
        while True:
            row = self.db.execute('SELECT id,path,payload FROM deliveries WHERE held_reason IS NULL AND id > ? ORDER BY id LIMIT 1', (last,)).fetchone()
            if row is None: return delivered
            last = row[0]
            payload = json.loads(row[2])
            key = group(payload) if group is not None else None
            if key is not None and key in blocked:
                continue  # behind this group's parked record: order within a group is kept
            try:
                sender(row[1], payload)
            except Refused as refusal:
                if group is None: raise
                self.hold(row[0], f'Refused: {refusal}')
                blocked.add(key)
                self.parked += 1
                print(json.dumps({'outboxParkedId': row[0], 'group': key, 'reason': str(refusal),
                                  'action': 'Resolve it in the plant system, then retry this record (outbox.py --retry).'}), flush=True)
                continue
            except Exception:
                print(json.dumps({'outboxBlockedId':row[0], 'action':'Inspect retained record locally; resolve or explicitly hold after review.'}), flush=True)
                raise
            with self.db:
                self.db.execute('INSERT OR IGNORE INTO delivered_fingerprints(fingerprint) SELECT fingerprint FROM deliveries WHERE id=?', (row[0],))
                self.db.execute('DELETE FROM deliveries WHERE id=?', (row[0],))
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
