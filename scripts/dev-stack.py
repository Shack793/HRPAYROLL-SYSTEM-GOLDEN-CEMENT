#!/usr/bin/env python3
"""Start the existing local stack without resetting data or duplicating healthy processes.

    python3 scripts/dev-stack.py                    everything on localhost: sign in at http://localhost:3000 or :8000
    python3 scripts/dev-stack.py --public-url URL   the same, plus a copy reachable through one forwarded port
    python3 scripts/dev-stack.py --status           what is running

VS Code port forwarding: in the Ports panel forward port 8088, copy its address (https://...-8088....devtunnels.ms)
and run with --public-url and that address. Localhost keeps working exactly as before; the tunnel gets its own copy
of Finance (a production build on 3001) and HR (on 8001) behind a small gateway on 8088 (scripts/dev-gateway.mjs),
which also serves the Keycloak sign-in pages, like production's nginx. Both copies share the API, the database
and Keycloak, which answers each visitor on the address they came in on. Running without --public-url stops the
tunnel's copy again. A port's visibility is Private by default (your GitHub sign-in); set it to Public to share it.
"""
import json
import os
import shutil
from pathlib import Path
import signal
import socket
import subprocess
import sys
import time
from urllib.parse import urlencode, urlsplit
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parent.parent
RUNTIME = ROOT / ".local"
MODE_FILE = RUNTIME / "dev-mode"   # the public address the tunnel copy was started for; empty when there is none
KEYCLOAK = "http://localhost:8180"
GATEWAY_PORT = 8088
LOCAL_BACKCHANNEL_URLS = {
    "finance-web": "http://localhost:3000/api/auth/backchannel-logout",
    "hr-web": "http://localhost:8000/hr/sso/keycloak/backchannel-logout",
}


def local_hr_port():
    """HR's port on this computer: HR_PORT, else the port of the web app's HR_URL (its .env.local), else 8000.

    A computer where another program already holds 8000 sets HR_URL=http://localhost:8010/ for the web app, and HR
    then starts there, so the web app's HR links and HR itself agree."""
    if os.environ.get("HR_PORT"):
        return int(os.environ["HR_PORT"])
    url = os.environ.get("HR_URL", "")
    env_file = ROOT / "apps/finance-web/.env.local"
    if not url and env_file.exists():
        for line in env_file.read_text().splitlines():
            if line.startswith("HR_URL="):
                url = line.split("=", 1)[1].strip().strip("'\"")
    parts = urlsplit(url) if url else None
    if parts and parts.hostname in ("localhost", "127.0.0.1") and parts.port:
        return parts.port
    return 8000


# The key HR uses to put mail into My MailBox on this computer; a fixed value, for local use only.
LOCAL_MAIL_DELIVER_KEY = os.environ.get("MAIL_DELIVER_KEY", "local-only-my-mailbox-delivery-key-0001")


def services(public):
    """(name, port, health address, command, folder, environment, start-up timeout), in start order."""
    # The API's database follows PGPORT_LOCAL (as scripts/dev-postgres.sh does) unless FINANCE_DB_URL says otherwise.
    db_env = {} if os.environ.get("FINANCE_DB_URL") or not os.environ.get("PGPORT_LOCAL") else {
        "FINANCE_DB_URL": f"jdbc:postgresql://127.0.0.1:{os.environ['PGPORT_LOCAL']}/finance"}
    hr_port = local_hr_port()
    # HR's forked PHP workers crash on macOS when the database driver looks for Kerberos tickets on its first
    # connection (it reads system settings, which a forked process can't). The local database never uses Kerberos.
    no_kerberos = {"PGGSSENCMODE": "disable"}
    # HR delivers employees' e-mail into their My MailBox through the local API (no Mailpit); the key is local-only.
    deliver = {"MY_MAILBOX_URL": "http://localhost:8080", "MY_MAILBOX_KEY": LOCAL_MAIL_DELIVER_KEY}
    hr_env = {**no_kerberos, **deliver} if hr_port == 8000 else {**no_kerberos, **deliver,
        "HR_PORT": str(hr_port), "APP_URL": f"http://localhost:{hr_port}",
        "KEYCLOAK_REDIRECT_URI": f"http://localhost:{hr_port}/hr/sso/keycloak/callback"}
    found = [
        ("mail", 8025, "http://127.0.0.1:8025/", ["bash", "scripts/dev-mail.sh"], ROOT, {}, 150),
        ("keycloak", 8180, f"{KEYCLOAK}/realms/pms/.well-known/openid-configuration", ["bash", "scripts/dev-keycloak.sh"], ROOT, {}, 150),
        # eMeet's video server, on computers that have it (brew install livekit). It reports joins and leaves to the API.
        *([("video", 7880, "http://127.0.0.1:7880/", ["livekit-server", "--config", "infra/livekit/livekit.dev.yaml"],
            ROOT, {}, 60)] if shutil.which("livekit-server") else []),
        # Copies of compiled classes that iCloud makes ("X 2.class") would give the API two main classes and two of
        # each migration, so they are removed before it starts.
        # With a tunnel copy the API also accepts tokens issued for the tunnel's address (see ExtraIssuersConfig).
        ("api", 8080, "http://localhost:8080/actuator/health",
         ["bash", "-c", "find target \\( -name '* [0-9]' -o -name '* [0-9].*' \\) -prune -exec rm -rf {} + 2>/dev/null;"
                        " exec ./mvnw -q spring-boot:run"], ROOT / "apps/finance-api",
         {**db_env, "MAIL_DELIVER_KEY": LOCAL_MAIL_DELIVER_KEY,
          **({"FINANCE_EXTRA_ISSUERS": f"{public}/realms/pms"} if public else {})}, 150),
        # Same for the web app's build cache, which refuses to open with a stray copy in it.
        ("web", 3000, "http://localhost:3000/",
         ["bash", "-c", "find apps/finance-web/.next \\( -name '* [0-9]' -o -name '* [0-9].*' \\) -prune -exec rm -rf {} + 2>/dev/null;"
                        " exec npm run dev"], ROOT, {}, 150),
        # The first start installs HR's packages and builds its front end, so it gets longer.
        ("hr", hr_port, f"http://localhost:{hr_port}/up", ["bash", "scripts/dev-hr.sh"], ROOT, hr_env, 900),
    ]
    if public:
        found += [
            # Sessions for the tunnel's Finance, which as a production build keeps them in Redis (memory only here).
            ("redis-tunnel", 6390, "tcp://127.0.0.1:6390",
             ["redis-server", "--port", "6390", "--bind", "127.0.0.1", "--save", "", "--appendonly", "no"], ROOT, {}, 30),
            # Finance for the tunnel: a production build (fast, and the dev server refuses other origins), started
            # beside the dev server. It builds into its own folder, so the dev server's open pages never reload.
            # Copies of generated files that iCloud makes ("x 2.ts") would fail its type check.
            ("web-tunnel", 3001, "http://localhost:3001/",
             ["bash", "-c", "find apps/finance-web/.next-tunnel \\( -name '* [0-9]' -o -name '* [0-9].*' \\) -prune -exec rm -rf {} + 2>/dev/null;"
                            " npm run build -w @pms/finance-web && cd apps/finance-web && exec npx next start --port 3001"], ROOT,
             {"APP_URL": public, "MODULE_CHOOSER_URL": f"{public}/", "OIDC_ISSUER": f"{public}/realms/pms",
              "OIDC_INTERNAL_URL": KEYCLOAK, "REDIS_URL": "redis://127.0.0.1:6390", "NEXT_DIST_DIR": ".next-tunnel"}, 900),
            # HR for the tunnel: same code, data and sessions; browsers are sent to the public address, while its
            # own calls to Keycloak go to localhost on behalf of that address.
            ("hr-tunnel", 8001, "http://localhost:8001/up", ["bash", "scripts/dev-hr.sh"], ROOT, {**no_kerberos,
                "HR_PORT": "8001", "APP_URL": public, "KEYCLOAK_BASE_URL": public, "KEYCLOAK_INTERNAL_URL": KEYCLOAK,
                "KEYCLOAK_REDIRECT_URI": f"{public}/hr/sso/keycloak/callback",
                "FINANCE_LOCAL_APP_URL": f"{public}/finance", "PLANT_LOCAL_APP_URL": f"{public}/operations",
                "TRUSTED_PROXIES": "127.0.0.1", "SESSION_SECURE_COOKIE": "true", "WEBAUTHN_RP_ID": urlsplit(public).hostname}, 300),
            ("gateway", GATEWAY_PORT, f"http://127.0.0.1:{GATEWAY_PORT}/up", ["node", "scripts/dev-gateway.mjs"], ROOT,
             {"FINANCE_PORT": "3001", "HR_PORT": "8001"}, 30),
        ]
    return found


def listening(port):
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=1):
            return True
    except OSError:
        return False


def healthy(url):
    if url.startswith("tcp://"):
        return listening(int(url.rsplit(":", 1)[1]))
    try:
        with urlopen(url, timeout=3) as response:
            return response.status == 200
    except Exception:
        return False


def ensure(name, port, url, command, cwd, extra_env, timeout):
    """Start the service unless it is already up; True when this call started it."""
    if healthy(url):
        print(f"{name}: ready", flush=True)
        return False
    log_path = RUNTIME / f"dev-{name}.log"
    process = None
    if not listening(port):
        with log_path.open("ab") as log:
            process = subprocess.Popen(command, cwd=cwd, env={**os.environ, **extra_env}, stdin=subprocess.DEVNULL,
                                       stdout=log, stderr=subprocess.STDOUT, start_new_session=True)
        (RUNTIME / f"dev-{name}.pid").write_text(str(process.pid))
        print(f"{name}: starting; log {log_path.relative_to(ROOT)}", flush=True)
    else:
        print(f"{name}: waiting for the existing process on port {port}", flush=True)
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if healthy(url):
            print(f"{name}: ready", flush=True)
            return process is not None
        if process is not None and process.poll() is not None:
            raise RuntimeError(f"{name} stopped during startup. Check {log_path}.")
        time.sleep(0.5)
    raise RuntimeError(f"{name} did not become ready on port {port}. Check {log_path}.")


def stop(name, port):
    """Stops a service: the process group this script started it in, and anything else listening on its port."""
    pid_file = RUNTIME / f"dev-{name}.pid"
    if pid_file.exists():
        try:
            leader = int(pid_file.read_text())
            if os.getpgid(leader) == leader:
                os.killpg(leader, signal.SIGTERM)
        except (ValueError, ProcessLookupError, PermissionError):
            pass
    listeners = subprocess.run(["lsof", "-nP", f"-iTCP:{port}", "-sTCP:LISTEN", "-t"], capture_output=True, text=True).stdout.split()
    for pid in listeners:
        try:
            os.kill(int(pid), signal.SIGTERM)
        except ProcessLookupError:
            pass
    deadline = time.monotonic() + 20
    while listening(port) and time.monotonic() < deadline:
        time.sleep(0.5)
    # PHP's server workers can outlive a polite stop; force whatever still holds the port.
    for pid in subprocess.run(["lsof", "-nP", f"-iTCP:{port}", "-sTCP:LISTEN", "-t"], capture_output=True, text=True).stdout.split():
        try:
            os.kill(int(pid), signal.SIGKILL)
        except ProcessLookupError:
            pass
    deadline = time.monotonic() + 10
    while listening(port) and time.monotonic() < deadline:
        time.sleep(0.5)
    if listening(port):
        raise RuntimeError(f"{name} on port {port} did not stop; stop it by hand and run this again.")
    print(f"{name}: stopped", flush=True)


def configure_sign_in_clients(public):
    """Keep the sign-in clients on the active address: localhost stays allowed, and the single
    back-channel logout URL points at the tunnel copies while the tunnel is running."""
    login = urlencode({"client_id": "admin-cli", "grant_type": "password",
                       "username": os.environ.get("KC_BOOTSTRAP_ADMIN_USERNAME", "admin"),
                       "password": os.environ.get("KC_BOOTSTRAP_ADMIN_PASSWORD", "admin")}).encode()
    with urlopen(Request(f"{KEYCLOAK}/realms/master/protocol/openid-connect/token", data=login), timeout=10) as response:
        token = json.load(response)["access_token"]

    def call(path, body=None):
        request = Request(f"{KEYCLOAK}/admin/realms/pms{path}", method="PUT" if body else "GET",
                          data=json.dumps(body).encode() if body else None,
                          headers={"Authorization": f"Bearer {token}", "Content-Type": "application/json"})
        with urlopen(request, timeout=10) as response:
            return json.load(response) if response.status == 200 else None

    clients = {
        "finance-web": ("/api/auth/callback", "/api/auth/backchannel-logout", [f"{public}/"]),
        "hr-web": ("/hr/sso/keycloak/callback", "/hr/sso/keycloak/backchannel-logout", [f"{public}/", public]),
    }
    for client_id, (callback, backchannel, after_logout) in clients.items():
        client = call(f"/clients?clientId={client_id}")[0]
        attributes = client.setdefault("attributes", {})
        if public:
            redirect = public + callback
            client["redirectUris"] = client.get("redirectUris", []) + [u for u in [redirect] if u not in client.get("redirectUris", [])]
            client["webOrigins"] = client.get("webOrigins", []) + ([public] if public not in client.get("webOrigins", []) else [])
            current = [u for u in attributes.get("post.logout.redirect.uris", "").split("##") if u]
            attributes["post.logout.redirect.uris"] = "##".join(current + [u for u in after_logout if u not in current])
        attributes["backchannel.logout.url"] = public + backchannel if public else LOCAL_BACKCHANNEL_URLS[client_id]
        call(f"/clients/{client['id']}", client)
    print(f"keycloak: sign-in clients use {'the public address ' + public if public else 'localhost'}", flush=True)


def public_address(args):
    if "--public-url" not in args:
        return ""
    index = args.index("--public-url")
    address = args[index + 1].rstrip("/") if index + 1 < len(args) else ""
    parts = urlsplit(address)
    if parts.scheme not in ("http", "https") or not parts.hostname or parts.path or parts.query:
        raise RuntimeError("--public-url needs a bare address, e.g. https://abcd1234-8088.euw.devtunnels.ms")
    return address


def main():
    args = sys.argv[1:]
    RUNTIME.mkdir(exist_ok=True)
    previous = MODE_FILE.read_text().strip() if MODE_FILE.exists() else ""
    if "--status" in args:
        database = listening(int(os.environ.get("PGPORT_LOCAL", "55432")))
        states = [("database", database)] + [(s[0], healthy(s[2])) for s in services(previous)]
        for name, ok in states:
            print(f"{name}: {'ready' if ok else 'not ready'}")
        print(f"address: {previous or 'localhost'}")
        return 0 if all(ok for _, ok in states) else 1
    public = public_address(args)
    if public != previous:
        # The tunnel copy reads its address when it starts, so a new address (or none) restarts that copy and
        # the API, which accepts the tunnel's tokens. Everything else on localhost keeps running untouched.
        tunnel = {"redis-tunnel", "web-tunnel", "hr-tunnel", "gateway", "api"}
        for name, port, *_ in reversed(services(previous or "http://placeholder.invalid")):
            if name in tunnel and listening(port):
                stop(name, port)
        MODE_FILE.write_text(public)
    subprocess.run(["bash", "scripts/dev-postgres.sh"], cwd=ROOT, check=True)
    for service in services(public):
        ensure(*service)
        if service[0] == "keycloak" and (public or previous):
            configure_sign_in_clients(public)
    if public:
        print(f"Golden Cement SmartProSys is ready on http://localhost:3000 and at {public} (VS Code Ports panel: "
              f"port {GATEWAY_PORT}). Stop the tunnel copy: python3 scripts/dev-stack.py", flush=True)
    else:
        print(f"Golden Cement SmartProSys is ready: sign in at http://localhost:3000 or http://localhost:{local_hr_port()}",
              flush=True)
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, RuntimeError, subprocess.CalledProcessError) as error:
        print(str(error), file=sys.stderr)
        sys.exit(1)
