# infra/test-server

The first single-module test stack (`goldencement.169-58-166-26.sslip.io`, 28 Nov 2026) was retired on
4 Dec 2026 in favour of the team's 3-in-1 site, gc3. Its deploy kit is gone.

Only `postgres-init.sh` remains, and it must stay at this path: the 3-in-1 stack's PostgreSQL container runs it
on first start (`infra/3in1/docker-compose.yml` mounts `../test-server/postgres-init.sh`), creating the Keycloak
database and the Finance application's login.

To release, roll back or reset Finance's demo data on gc3, use `scripts/gc3.sh` (see `infra/3in1/README.md`).
