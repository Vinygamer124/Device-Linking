# Rendezvous + relay + STUN server

> **No longer used by the app.** Device Linking now connects through Iroh (see the top-level README). This folder is kept only
> for reference and can be deleted.

A single Node.js file (>= 18) with no external dependencies. Tested end to end: `npm test` (ECDSA authentication, blocking ID
takeover, blocking strangers from the relay, 8 MiB relayed through nested mutual TLS, session expiry, STUN).

## Run
```sh
./gen-cert.sh ./data            # create a self-signed certificate and print its fingerprint
node server.js --data=./data --port=7443 --stun-port=3478 [--relay-max-gb=50]
```
Open in the firewall: TCP 7443 and UDP 3478, 3479. The server prints a line `wdsr://<address>:7443?fp=…`: replace
`<address>` with the public IP or domain and paste it into Settings → Connect across networks on every phone. Don't put it
behind an HTTP reverse proxy (it needs raw TLS). Run it under systemd and keep `data/devices.json` (the registered public
keys; if it is lost, whoever arrives first can reclaim the ID of an offline phone, though they still can't get past the
phone-to-phone TLS authentication).

## Trust model
- The server is untrusted for content: pinned mutual TLS between the two phones runs inside the relay / hole-punched channel,
  and files are additionally AES-256-GCM encrypted beforehand. The server sees: device IDs, IPs, who connects to whom, timing
  and byte counts.
- Phones authenticate to the server with an ECDSA signature from a Keystore key (the public key is stored on first sight,
  TOFU).
- Limits: 30 connection requests/minute/device, 4 concurrent sessions/device, 500 sessions in total, 50 GiB/session, a relay
  idle for 120 seconds is cut.
