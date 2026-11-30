#!/usr/bin/env python3
"""Start the existing local stack without resetting data or duplicating healthy processes."""
import os
from pathlib import Path
import socket
import subprocess
import sys
import time
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parent.parent
RUNTIME = ROOT / ".local"
SERVICES = [
    ("mail", 8025, "http://127.0.0.1:8025/", ["bash", "scripts/dev-mail.sh"], ROOT),
    ("keycloak", 8180, "http://localhost:8180/realms/pms/.well-known/openid-configuration", ["bash", "scripts/dev-keycloak.sh"], ROOT),
    ("api", 8080, "http://localhost:8080/actuator/health", ["./mvnw", "-q", "spring-boot:run"], ROOT / "apps/finance-api"),
    ("web", 3000, "http://localhost:3000/finance/signed-out", ["npm", "run", "dev"], ROOT),
    # The first start installs HR's packages and builds its front end, so it gets longer.
    ("hr", 8000, "http://localhost:8000/up", ["bash", "scripts/dev-hr.sh"], ROOT, 900),
]


def listening(port):
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=1):
            return True
    except OSError:
        return False


def healthy(url):
    try:
        with urlopen(url, timeout=3) as response:
            return response.status == 200
    except Exception:
        return False


def ensure(name, port, url, command, cwd, timeout=150):
    if healthy(url):
        print(f"{name}: ready", flush=True)
        return
    log_path = RUNTIME / f"dev-{name}.log"
    process = None
    if not listening(port):
        with log_path.open("ab") as log:
            process = subprocess.Popen(command, cwd=cwd, env=os.environ.copy(), stdin=subprocess.DEVNULL,
                                       stdout=log, stderr=subprocess.STDOUT, start_new_session=True)
        (RUNTIME / f"dev-{name}.pid").write_text(str(process.pid))
        print(f"{name}: starting; log {log_path.relative_to(ROOT)}", flush=True)
    else:
        print(f"{name}: waiting for the existing process on port {port}", flush=True)
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if healthy(url):
            print(f"{name}: ready", flush=True)
            return
        if process is not None and process.poll() is not None:
            raise RuntimeError(f"{name} stopped during startup. Check {log_path}.")
        time.sleep(0.5)
    raise RuntimeError(f"{name} did not become ready on port {port}. Check {log_path}.")


def main():
    if "--status" in sys.argv:
        states = [("database", listening(55432))] + [(s[0], healthy(s[2])) for s in SERVICES]
        for name, ok in states:
            print(f"{name}: {'ready' if ok else 'not ready'}")
        return 0 if all(ok for _, ok in states) else 1
    RUNTIME.mkdir(exist_ok=True)
    subprocess.run(["bash", "scripts/dev-postgres.sh"], cwd=ROOT, check=True)
    for service in SERVICES:
        ensure(*service)
    print("Golden Cement Ghana Ltd. is ready: sign in at http://localhost:8000 (HR & Payroll, Finance & Billing, Plant Operations)", flush=True)
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, RuntimeError, subprocess.CalledProcessError) as error:
        print(str(error), file=sys.stderr)
        sys.exit(1)
