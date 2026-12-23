# DER Deployment

Operational artefacts: nginx vhosts, systemd units, PostgreSQL config, TLS helpers, Debian + tarball packaging, install / upgrade / rollback scripts, and the pilot runbook.

**These are documentation-grade templates, not turnkey production configuration.** Pin a compatible DHIS2, Java, PostgreSQL and OS version; configure TLS certificates and DNS; secure service credentials and backup storage. DER operates beside a separately installed DHIS2 Core instance.

---

## Contents

```
deployment/
├── README.md                     # this file
├── nginx/                        # TLS termination + reverse-proxy -> DER server (:8085)
├── packages/
│   ├── deb/                      # Debian package builder (dpkg-deb)
│   │   ├── DEBIAN/{control,postinst,prerm}
│   │   └── build.sh              # Assembles .deb from server fat jar + admin-ui dist
│   └── tarball/                  # Portable tarball builder + installer
│       ├── build.sh
│       └── install.sh
├── pilot/                        # Pilot deployment runbook + topology
├── postgresql/                   # pg_hba, postgresql.conf defaults, tuning notes
├── scripts/
│   ├── deploy/                   # install / upgrade / rollback helpers
│   ├── install/                  # bootstrap-host.sh (fresh VM)
│   ├── der-manager.sh            # Day-2 operational CLI
│   └── release.sh                # Cuts a VERSION, tags, drafts release notes
│  └── systemd/
│  └── tls/                       # Cert generation (self-signed for lab; letsencrypt for pilot)
```

## Component responsibilities

### `nginx/`
TLS termination, HSTS, HTTP->HTTPS redirect, reverse-proxy to the DER server on `:8085`. Separates certificate management from the Spring Boot process so cert rotation doesn't require a server restart.

### `systemd/`
Unit files for the DER server (and optionally the agent). Ties the JVM to the host's resource limits, journal, and restart policy. Tails `/var/log/der/` by default.

### `postgresql/`
Reference `pg_hba.conf`, `postgresql.conf` tuning snippets (shared_buffers, WAL, autovacuum thresholds), and the recommended DER user + role. **PostgreSQL 17** is the pinned version.

### `tls/`
Self-signed cert generation for lab use; a template for `certbot`-based Let's Encrypt in the pilot. Never commit live private keys.

### `packages/deb/`
Debian package builder. Produces `der_<version>_all.deb` from:
- the server fat jar at `server/target/der-server-<version>.jar`
- the admin UI dist at `server/admin-ui/dist/`
- `postinst` / `prerm` scripts that set up the service account, create `/opt/der/`, install the systemd unit, and run Flyway on first boot

```bash
bash deployment/packages/deb/build.sh
```

Output lands in `dist/der_<version>_all.deb` (gitignored).

### `packages/tarball/`
Portable tarball + `install.sh` for air-gapped pilot sites where `apt` isn't practical.

```bash
bash deployment/packages/tarball/build.sh
```

Output: `dist/der-<version>-portable.tar.gz`.

### `pilot/`
The pilot deployment runbook -- topology diagrams, DNS + IP plan, LAN discovery, device provisioning sequence, rollback drill. Lives beside the deployment artefacts so a new site operator reads it before touching `install.sh`.

### `scripts/deploy/`
- `install.sh` -- fresh-install flow (fetch package -> run postinst -> smoke-test).
- `upgrade.sh` -- safe upgrade (snapshot DB -> stop service -> swap jar -> migrate -> start -> health probe -> rollback on failure).
- `rollback.sh` -- restore previous jar + optional DB snapshot restore.
- `connectivity-policy.yml` -- allowed outbound hosts for air-gap pilot audit.
- `_test_install_lifecycle.sh` -- exercises install -> upgrade -> rollback on a disposable VM.

### `scripts/install/bootstrap-host.sh`
Idempotent setup of a fresh VM: installs JDK 21, PostgreSQL 17, nginx, systemd timers, creates the DER service account, and prepares `/opt/der/` and `/var/log/der/`.

## Typical day-1 install (lab)

```bash
# On a fresh Ubuntu 22.04 VM
sudo bash deployment/scripts/install/bootstrap-host.sh
sudo cp dist/der_<version>_all.deb /tmp/
sudo apt install /tmp/der_<version>_all.deb
sudo systemctl enable --now der
curl http://localhost:8085/edge-api/v1/system/health
```

## Day-2 operations

Use [`scripts/der-manager.sh`](scripts/der-manager.sh) for routine admin:

- `der-manager status` -- service state + health probe + last 20 journal lines
- `der-manager backup` -- ad-hoc backup via the server's `/edge-api/v1/backup` endpoint
- `der-manager upgrade <version>` -- fetch + verify + apply an upgrade
- `der-manager journal-stats` -- pending / drained / failed counts

## Air-gap deployment

For sites with no internet:

1. Build `der-<version>-portable.tar.gz` on a connected build box.
2. Transfer it over whatever offline medium.
3. On the target host, `tar xzf der-<version>-portable.tar.gz && bash install.sh`.
4. All `scripts/evaluation/*` data stays local (no telemetry).
5. Audit outbound allowlist against [`deployment/scripts/deploy/connectivity-policy.yml`](scripts/deploy/connectivity-policy.yml).

## Pointers

- Admin UI config: [`server/admin-ui/README.md`](../server/admin-ui/README.md)
- Server config + env vars: [`server/README.md`](../server/README.md#configuration)
- Deployment chapter of the manual: [section 18](../docs/DER_System_Documentation.md#18-build-installation-configuration-and-deployment)
- Backup + restore: `server/src/main/java/ug/ac/mak/der/sync/backup/`
