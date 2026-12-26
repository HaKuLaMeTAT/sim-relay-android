#!/usr/bin/env python3
"""Receive-only SMS relay for a local Asterisk lab. No SMS text in logs.
AMI success is a handoff acknowledgement, not proof of handset delivery.
"""
import base64
import json
import os
import re
import socket
import sqlite3
import subprocess
import sys
import time
from pathlib import Path
from urllib.parse import quote

os.umask(0o077)
CONFIG = Path(os.environ.get('SIM_SMS_CONFIG', str(Path.home()/'.config/sim-relay-sms/config.json')))

def connect(path):
    db = sqlite3.connect(path, timeout=10)
    db.execute('PRAGMA journal_mode=WAL')
    db.execute('PRAGMA synchronous=FULL')
    db.execute('CREATE TABLE IF NOT EXISTS sms (id TEXT PRIMARY KEY, sender TEXT NOT NULL, body TEXT NOT NULL, subscription TEXT, received REAL NOT NULL, state TEXT NOT NULL DEFAULT "pending", attempts INTEGER NOT NULL DEFAULT 0, next REAL NOT NULL DEFAULT 0)')
    return db

def enqueue(db, mid, sender64, body64, subscription):
    if not re.fullmatch('[0-9a-f]{64}', mid):
        raise ValueError('invalid message id')
    sender = base64.b64decode(sender64, validate=True).decode('utf-8')
    body = base64.b64decode(body64, validate=True).decode('utf-8')
    if not sender or len(sender)>256 or not body or len(body.encode())>65536:
        raise ValueError('invalid message size')
    with db:
        result = db.execute('INSERT OR IGNORE INTO sms(id,sender,body,subscription,received) VALUES(?,?,?,?,?)', (mid,sender,body,subscription,time.time()))
    return result.rowcount == 1

def agi_get(expression):
    print('GET FULL VARIABLE "'+expression+'"', flush=True)
    line = sys.stdin.readline().strip()
    match = re.fullmatch(r'200 result=1 \((.*)\)', line)
    if not match:
        raise ValueError('AGI variable unavailable')
    return match.group(1)

def ingest(config):
    while sys.stdin.readline().strip():
        pass
    db = connect(config['database'])
    try:
        enqueue(db, agi_get('${MESSAGE_DATA(X-VSA-SMS-ID)}'),
                agi_get('${MESSAGE_DATA(X-VSA-SMS-From-B64)}'),
                agi_get('${BASE64_ENCODE(${MESSAGE(body)})}'),
                agi_get('${MESSAGE_DATA(X-VSA-SMS-Subscription)}'))
        print('SET VARIABLE SMS_QUEUED 1', flush=True)
        sys.stdin.readline()
    finally:
        db.close()

class Manager:
    def __init__(self, config):
        self.sock = socket.create_connection(('127.0.0.1', config['ami_port']), timeout=5)
        self.file = self.sock.makefile('rb')
        self.file.readline()  # greeting
        response = self.action({'Action':'Login','Username':config['ami_user'], 'Secret':config['ami_secret'], 'Events':'off'})
        if response.get('Response')!='Success':
            self.close()
            raise RuntimeError('AMI authentication failed')
    def action(self, fields):
        for value in fields.values():
            if '\r' in str(value) or '\n' in str(value):
                raise ValueError('invalid AMI field')
        self.sock.sendall(('\r\n'.join(f'{k}: {v}' for k,v in fields.items())+'\r\n\r\n').encode())
        while True:
            reply = {}
            while True:
                raw = self.file.readline()
                if not raw:
                    raise EOFError('AMI disconnected')
                line = raw.decode('utf-8',errors='replace').strip('\r\n')
                if not line:
                    break
                if ': ' in line:
                    k,v = line.split(': ',1); reply[k]=v
            if 'Response' in reply:
                return reply
    def close(self):
        self.file.close(); self.sock.close()

def dispatch(config, db):
    rows = db.execute('SELECT id,sender,body,attempts FROM sms WHERE state="pending" AND next<=? ORDER BY received LIMIT 10',(time.time(),)).fetchall()
    if not rows:
        return
    destination = config['destination']
    if config.get('route_config'):
        from relay_route import lookup
        uri = lookup(destination, config['route_config'])
        if not uri:
            return
        destination += '/' + uri
    else:
        contacts = subprocess.run(['/usr/sbin/asterisk','-C',config['asterisk_config'],'-rx','pjsip show contacts'],capture_output=True,text=True,timeout=5)
        if not re.search(r'Contact:\s+'+re.escape(config['destination'])+r'/sips?:', contacts.stdout):
            return  # retain while the client is unregistered
    manager = Manager(config)
    try:
        for mid,sender,body,attempts in rows:
            with db:
                db.execute('UPDATE sms SET attempts=attempts+1,next=? WHERE id=?',(time.time()+60,mid))
            reply = manager.action({'Action':'MessageSend','Destination':'pjsip:'+destination,
                'From':'sip:'+quote(sender,safe='+-._')+'@'+config['domain'],
                'Base64Body':base64.b64encode(body.encode()).decode(), 'Variable':'X-VSA-SMS-ID='+mid})
            with db:
                if reply.get('Response') == 'Success':
                    db.execute('UPDATE sms SET state="submitted" WHERE id=?',(mid,))
                else:
                    db.execute('UPDATE sms SET next=? WHERE id=?',(time.time()+min(900,30*2**min(attempts,5)),mid))
    finally:
        manager.close()

def main():
    config=json.loads(CONFIG.read_text())
    if sys.argv[1:]==['ingest']:
        try: ingest(config)
        except Exception:
            # Do not log SMS text or credentials; alert operator through Asterisk.
            print('VERBOSE "SMS relay ingest failed; inspect local queue" 1',flush=True)
            sys.stdin.readline()
            return 1
    else:
        db=connect(config['database'])
        while True:
            try: dispatch(config,db)
            except Exception as exc: print('SMS relay dispatch retry: '+type(exc).__name__,file=sys.stderr,flush=True)
            if sys.argv[1:]==['once']: break
            time.sleep(10)
    return 0

if __name__=='__main__':
    sys.exit(main())
