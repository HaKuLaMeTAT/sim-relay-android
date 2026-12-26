#!/usr/bin/python3
"""Choose one qualified registration for calls, SMS and status notifications."""
import json
import re
import secrets
import socket
import sys
import time
from pathlib import Path


class Ami:
    def __init__(self, config):
        self.sock = socket.create_connection(('127.0.0.1', config['ami_port']), timeout=5)
        self.file = self.sock.makefile('rb')
        self.file.readline()
        try:
            self.action('Login', Username=config['ami_user'], Secret=config['ami_secret'], Events='off')
        except Exception:
            self.close()
            raise

    def frame(self):
        result = {}
        total = 0
        while True:
            raw = self.file.readline(16385)
            total += len(raw)
            if not raw or total > 65536:
                raise ConnectionError('Invalid AMI frame')
            line = raw.decode(errors='replace').strip('\r\n')
            if not line:
                if result:
                    return result
                continue
            if ': ' in line:
                key, value = line.split(': ', 1)
                result[key] = value

    def action(self, action, complete=None, **fields):
        aid = secrets.token_hex(8)
        fields = dict(Action=action, ActionID=aid, **fields)
        if any('\r' in str(v) or '\n' in str(v) for v in fields.values()):
            raise ValueError('Invalid AMI value')
        self.sock.sendall(('\r\n'.join(f'{k}: {v}' for k, v in fields.items()) + '\r\n\r\n').encode())
        events = []
        deadline = time.monotonic() + 8
        while time.monotonic() < deadline:
            frame = self.frame()
            if frame.get('ActionID') != aid:
                continue
            if frame.get('Response') == 'Error':
                if (action == 'PJSIPShowContacts' and not events
                        and frame.get('Message', '').lower().rstrip('.') == 'no contacts found'):
                    return []
                raise ConnectionError('AMI action rejected')
            if frame.get('Response') == 'Success' and not complete:
                return frame
            if frame.get('Event') == complete:
                return events
            if 'Event' in frame:
                events.append(frame)
        raise TimeoutError('AMI action timed out')

    def close(self):
        self.file.close()
        self.sock.close()


def select_uri(contacts, endpoint, now=None):
    now = time.time() if now is None else now
    candidates = []
    for c in contacts:
        if c.get('Endpoint') != endpoint or c.get('Status') != 'Reachable':
            continue
        expires = str(c.get('ExpirationTime', '0'))
        if not expires.isdigit() or (int(expires) and int(expires) <= now):
            continue
        uri = c.get('Uri', '')
        # Restrict dynamic dial strings to a single SIP target with safe parameters.
        if not re.fullmatch(r'sips?:[a-zA-Z0-9_.+~-]+@[a-zA-Z0-9.:\[\]-]+(?:;[a-zA-Z0-9_.:+%~=\[\]-]+)*', uri):
            continue
        direct = 'sipis' not in c.get('UserAgent', '').lower()
        candidates.append((direct, int(expires), uri))
    return max(candidates)[2] if candidates else None


def lookup(endpoint, config_path='/etc/sim-relay/monitor.json'):
    config = json.loads(Path(config_path).read_text())
    if endpoint != config['destination']:
        raise ValueError('Unexpected destination')
    manager = Ami(config)
    try:
        contacts = manager.action('PJSIPShowContacts', complete='ContactListComplete')
        return select_uri(contacts, endpoint)
    finally:
        manager.close()


if __name__ == '__main__':
    import signal
    signal.alarm(3)
    while sys.stdin.readline().strip():
        pass
    uri = lookup(sys.argv[1])
    if uri:
        print('SET VARIABLE RELAY_URI "' + uri + '"', flush=True)
        sys.stdin.readline()
