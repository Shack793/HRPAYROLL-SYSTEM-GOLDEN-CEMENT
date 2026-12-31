#!/usr/bin/env python3
"""Postfix pipe. Success acknowledges durable database storage; every failure defers in Postfix's own queue."""
import json
import sys
from pathlib import Path
from urllib.request import Request
from urllib.parse import urlsplit


def main():
    try:
        config = json.loads(Path('/tmp/docker-mailserver/ingress.json').read_text())
        endpoint = config['url']
        if urlsplit(endpoint).scheme != 'https' or len(config['token']) < 32:
            raise ValueError('Invalid ingress configuration')
        if len(sys.argv) != 2 or '\n' in sys.argv[1] or '\r' in sys.argv[1]:
            raise ValueError('Invalid recipient')
        raw = sys.stdin.buffer.read(15 * 1024 * 1024 + 1)
        if len(raw) > 15 * 1024 * 1024:
            raise ValueError('Message size limit')
        request = Request(endpoint, data=raw, method='POST', headers={
            'Content-Type': 'message/rfc822',
            'X-Mail-Ingress-Key': config['token'],
            'X-Mail-Recipient': sys.argv[1],
        })
        # Never follow a redirect with the ingress secret attached.
        from urllib.request import HTTPRedirectHandler, build_opener
        class NoRedirect(HTTPRedirectHandler):
            def redirect_request(self, req, fp, code, msg, headers, newurl):
                return None
        with build_opener(NoRedirect()).open(request, timeout=45) as response:
            if response.status != 204:
                raise ValueError('Import was not acknowledged')
        return 0
    except Exception:
        # Do not print headers, message text, tokens, provider responses or addresses into logs.
        print('Webmail import deferred; check API connectivity, mailbox provisioning and ingress configuration.', file=sys.stderr)
        return 75


if __name__ == '__main__':
    sys.exit(main())
