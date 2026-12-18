# Groove Continuity Sidecar

Optional lightweight relay (`ghcr.io/filbr/groove-sidecar`) that lets your Groove devices control each other, hand off full queues, and sync E2E-encrypted search history **away from home** (or across VLANs / VPN subnets).

> **Do you need it?**
> - **Same home Wi-Fi / LAN:** **No.** Paired Groove devices already discover each other directly over encrypted LAN peer discovery (port `47823`) and support full live remote control, handover, and takeover out of the box across every music provider.
> - **Away from home (or across Tailscale / WireGuard / separate subnets):** Deploy the sidecar below.

---

## 1. Configure your provider(s)

Set one or more of the following environment variables in `compose.yaml` (you can enable multiple providers simultaneously in a single sidecar container):

| Provider | Environment variable(s) | How auth is verified |
| --- | --- | --- |
| **Navidrome / OpenSubsonic** | `NAVIDROME_URL` (or `GROOVE_SUBSONIC_URL`) | Verifies Subsonic API key or token/salt via `tokenInfo` / `ping` |
| **Jellyfin** | `GROOVE_JELLYFIN_URL` | Verifies `X-Emby-Token` against `/Users/Me` |
| **Emby** | `GROOVE_EMBY_URL` | Verifies `X-Emby-Token` against `/Users/Me` |
| **Plex** | `GROOVE_PLEX_ENABLED=true` *(optional `GROOVE_PLEX_URL`)* | Verifies `X-Plex-Token` against `https://plex.tv/api/v2/user` |
| **WebDAV** | `GROOVE_WEBDAV_URL` | Verifies HTTP Basic / Bearer credentials against your WebDAV root |
| **Lyrion Music Server (LMS)** | `GROOVE_LMS_URL` | Verifies `/jsonrpc.js` (`serverstatus`) and optional HTTP auth |

The sidecar **never stores credentials**: every WebSocket connection is verified live against your music server (cached briefly in memory), and devices only ever see other devices belonging to the same verified user. Search history is encrypted end-to-end with your paired devices' shared key (`e2e1:…`) before leaving the app, so the sidecar cannot read `/data` (and refuses plaintext).

---

## 2. Expose the sidecar to Groove

### Option A — Behind a reverse proxy *(recommended for public HTTPS servers)*

1. Put `groove-sidecar` on the same Docker network as your reverse proxy and music server(s).
2. Route **`https://<your-music-server>/groove/*`** (with WebSocket upgrade enabled) to `groove-sidecar:8090` — works on whichever provider host you signed in with (Navidrome, Jellyfin, Emby, Plex, WebDAV, or LMS):
   - **Caddy:**
     ```caddy
     handle /groove/* {
         reverse_proxy groove-sidecar:8090
     }
     ```
   - **Nginx:**
     ```nginx
     location /groove/ {
         proxy_pass http://groove-sidecar:8090;
         proxy_http_version 1.1;
         proxy_set_header Upgrade $http_upgrade;
         proxy_set_header Connection "upgrade";
         proxy_set_header Host $host;
     }
     ```
   - **Pangolin / Traefik:** add a path rule for `/groove/*` pointing to `groove-sidecar:8090`, using `/groove/health` as the health-check path.
3. Verify `https://<your-music-server>/groove/health` returns `groove-sidecar`. Groove discovers it automatically within 10 minutes or when brought to the front.

### Option B — Full local-IP / Tailscale setup *(no reverse proxy)*

If your music server is configured in Groove directly by a private LAN or Tailscale IP with a port (for example `http://192.168.1.10:4533`, `http://100.64.0.5:8096`, or `http://192.168.1.10:9000`):

1. Run `groove-sidecar` on the **same host** and publish port `8090`:
   ```yaml
   ports:
     - "8090:8090"
   ```
2. Verify `http://<your-local-ip>:8090/health` returns `groove-sidecar`.
3. Groove automatically probes `http://<host>:8090/health` for private LAN / Tailscale / `.local` server addresses — no reverse proxy or extra app configuration required.
