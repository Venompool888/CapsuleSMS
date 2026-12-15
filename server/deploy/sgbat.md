# Tailscale-only systemd deployment (example)

Replace `your-host`, `your-host.tailnet.ts.net`, and `100.x.y.z` with your own host name, Tailnet MagicDNS FQDN, and Tailscale IPv4 address.

- Tailnet HTTPS URL: `https://your-host.tailnet.ts.net:8444`
- Optional private Tailnet-IP fallback (only for explicitly configured private clients): `http://100.x.y.z:8445`
- Tailscale IPv4: `100.x.y.z`
- App listener: `127.0.0.1:8787`
- systemd unit: `capsule-sms-sync.service`
- Current release: `/opt/capsule-sms-sync/releases/<release-timestamp>`
- Current symlink: `/opt/capsule-sms-sync/current`
- Database: `/var/lib/capsule-sms-sync/capsule-sms.sqlite`
- Environment/credential file: `/etc/capsule-sms-sync.env`
- Keep `ALLOW_INSECURE_HTTP=0` and `TRUST_PROXY=1` when serving exclusively over Tailscale Serve HTTPS. Do not enable `TRUST_PROXY=1` behind a raw TCP proxy such as `systemd-socket-proxyd` because TCP proxies do not strip client-supplied `X-Forwarded-*` headers.

The application listener is loopback-only. Tailscale Serve owns port 8444 on the Tailscale IPv4 and IPv6 addresses. If a private client cannot resolve MagicDNS and explicitly requires an IP-bound socket proxy, configure `capsule-sms-sync-tailnet.socket` with `100.x.y.z:8445` and keep `TRUST_PROXY=0` on that listener. No public Caddy or Docker port is used for this deployment.

## Operations

```bash
ssh your-host 'systemctl status capsule-sms-sync.service --no-pager'
ssh your-host 'journalctl -u capsule-sms-sync.service -n 100 --no-pager'
ssh your-host 'tailscale serve status'
ssh your-host 'curl --fail --silent http://127.0.0.1:8787/healthz'
ssh your-host 'systemctl status capsule-sms-sync-tailnet.socket --no-pager'
```

Retrieve the generated administrator username or password only when needed. Do not paste the full environment file into logs or chat:

```bash
ssh your-host "sudo sed -n 's/^ADMIN_USERNAME=//p' /etc/capsule-sms-sync.env"
ssh your-host "sudo sed -n 's/^ADMIN_PASSWORD=//p' /etc/capsule-sms-sync.env"
```

Disable only this Tailscale entry without affecting other services:

```bash
ssh your-host 'tailscale serve --https=8444 off'
```

Rollback is performed by repointing `/opt/capsule-sms-sync/current` to a known-good release and restarting `capsule-sms-sync.service`. Do not delete the database during code rollback.
