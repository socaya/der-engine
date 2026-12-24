# coturn (TURN relay) for DER

TURN relay for WebRTC peer-to-peer data channels. Only needed when two clients can't reach each other directly -- typically because both are behind symmetric NAT (cellular-to-cellular, strict firewalls) or on networks that block UDP. On a flat clinic LAN STUN is sufficient and this is not needed.

- DER server exposes `GET /edge-api/v1/webrtc/ice-servers` which hands clients the STUN + TURN config.
- Clients (`client/runtime`, `client/mobile/android`) fetch that list and pass it to `RTCPeerConnection` so they can allocate a relay allocation on coturn when direct P2P fails.

---

## Deployment choices

### Option A -- long-term credentials (simplest)

Pick when you have a small, trusted operator group and are OK rotating the credential by hand every few months.

**coturn config** (`/etc/turnserver.conf`):

```ini
listening-port=3478
tls-listening-port=5349
listening-ip=<der-host-ip>
relay-ip=<der-host-ip>
realm=der.example.org
user=der-pilot:<strong-password>
fingerprint
no-stdout-log
log-file=/var/log/turnserver.log
cert=/etc/letsencrypt/live/der.example.org/fullchain.pem
pkey=/etc/letsencrypt/live/der.example.org/privkey.pem
```

**DER server config** (`/etc/der/pilot.env` or wherever your app config lives):

```ini
DER_WEBRTC_STUN_URLS=stun:stun.l.google.com:19302
DER_WEBRTC_TURN_URLS=turn:der.example.org:3478?transport=udp,turn:der.example.org:3478?transport=tcp,turns:der.example.org:5349?transport=tcp
DER_WEBRTC_TURN_USERNAME=der-pilot
DER_WEBRTC_TURN_CREDENTIAL=<strong-password>
```

Clients retrieve the credential once per session via the ICE-servers endpoint; it's not committed anywhere.

### Option B -- TURN-REST short-lived credentials (recommended)

Pick when you want per-call credentials that expire automatically. Uses coturn's `use-auth-secret` mode where credentials are an HMAC-SHA1 derivation of a shared secret and an expiry timestamp. **The secret only lives on the DER server and coturn** -- never on clients.

**coturn config** (`/etc/turnserver.conf`):

```ini
listening-port=3478
tls-listening-port=5349
listening-ip=<der-host-ip>
relay-ip=<der-host-ip>
realm=der.example.org
use-auth-secret
static-auth-secret=<48+ random bytes, base64>
fingerprint
no-stdout-log
log-file=/var/log/turnserver.log
cert=/etc/letsencrypt/live/der.example.org/fullchain.pem
pkey=/etc/letsencrypt/live/der.example.org/privkey.pem
```

**DER server config**:

```ini
DER_WEBRTC_STUN_URLS=stun:stun.l.google.com:19302
DER_WEBRTC_TURN_URLS=turn:der.example.org:3478?transport=udp,turn:der.example.org:3478?transport=tcp,turns:der.example.org:5349?transport=tcp
DER_WEBRTC_TURN_REST_SECRET=<same 48+ bytes from coturn>
DER_WEBRTC_TURN_TTL_SECONDS=3600
```

The server generates a per-call `username = <epoch-expiry>:<deviceId>` + HMAC-SHA1 credential every time a client calls `/edge-api/v1/webrtc/ice-servers`. Clients just pass those straight to `RTCPeerConnection` -- no client-side cryptography needed.

Rotate `DER_WEBRTC_TURN_REST_SECRET` (and `static-auth-secret` in coturn) by replacing it in both places and restarting both services. Existing sessions keep working until their credential expires.

## Install (Debian/Ubuntu)

```bash
sudo apt-get update
sudo apt-get install -y coturn
sudo sed -i 's|^#TURNSERVER_ENABLED=1|TURNSERVER_ENABLED=1|' /etc/default/coturn
sudo cp turnserver.conf.example /etc/turnserver.conf
sudo editor /etc/turnserver.conf    # fill in realm, ip, secret
sudo systemctl enable --now coturn
```

Open **UDP 3478**, **TCP 3478**, **TCP 5349 (TLS)**, and the relay port range (default 49152-65535/UDP) on the firewall. For a public pilot, put coturn behind a TLS-terminating load balancer or run it co-located with the DER server behind the same nginx used for the HTTPS API.

## Verification

- `GET /edge-api/v1/webrtc/ice-servers` should return `turnMode: "long-term"` or `turnMode: "rest"` once configured.
- Trace a session in the admin UI's P2P console -- the WebRTC `ice candidate-pair selected` event should show a `relay` candidate type when the direct path fails.
- `/var/log/turnserver.log` logs each allocation by username (TURN-REST username carries the deviceId suffix so you can cross-reference).

## Cost / risk notes

- A TURN relay **carries every byte** of relayed sessions. Size the host accordingly if you expect many concurrent relayed calls.
- DTLS is still end-to-end between the two browsers; coturn only sees encrypted SCTP over DTLS over UDP, so the relay is not a MITM against DER payloads.
- STUN-only mode (no coturn) is a valid production stance for a controlled LAN deployment -- TURN is an escape hatch for the pathological NAT case, not a default.
