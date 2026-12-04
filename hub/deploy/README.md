# Groove sidecar

Optional. Lets Groove devices control each other and share search history away from home. Without it, Groove still
hands off at home and offers "Continue here" anywhere.

1. Use `compose.yaml` (image `ghcr.io/filbr/groove-sidecar`, built by `.github/workflows/sidecar.yml`), or build it yourself.
2. Put it on a Docker network the reverse proxy and Navidrome are both on, and set `NAVIDROME_URL` to Navidrome's address there.
3. In the reverse proxy, send `https://<navidrome host>/groove/*` to the container's port 8090 (no other route).
   Health checks: `/health` inside the container; in Pangolin use `/groove/health` as the target's health check path.
4. `https://<navidrome host>/groove/health` should answer `groove-sidecar`. Groove picks it up within 10 minutes, or
   when brought to the front.

It never stores credentials: each connection's Subsonic credentials are checked with Navidrome (`tokenInfo`), and
devices only reach other devices of the same user. Search history is encrypted end to end with the paired devices'
shared key before leaving the app (`e2e1:…`), so the sidecar cannot read what it stores under `/data` (and refuses
plaintext).
