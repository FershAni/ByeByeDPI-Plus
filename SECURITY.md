# Security & Privacy Policy

## Supported Versions

| Version | Supported |
| --- | --- |
| `0.1.x` | Yes |

---

## Reporting a Vulnerability

If you discover a security vulnerability in **ByeByeDPI+**, please **do not** open a public GitHub Issue.

1. Use **GitHub Private Vulnerability Reporting** (*Security* → *Report a vulnerability* in this repository), or
2. Contact the maintainer via the project community channel ([t.me/byebyedpi_plus](https://t.me/byebyedpi_plus)) asking for a private contact to share details responsibly.

Please include:
- Affected version (`0.1.0`, ABI) and Android version.
- Minimal reproduction steps or proof-of-concept.
- Expected vs. actual impact.

---

## Verifying Official APK Releases

All official **ByeByeDPI+** releases published on [GitHub Releases](https://github.com/FershAni/ByeByeDPI-Plus/releases), [t.me/byebyedpi_plus_news](https://t.me/byebyedpi_plus_news), and [t.me/byebyedpi_plus](https://t.me/byebyedpi_plus) are signed with the same dedicated release signing key:

```text
Signer #1 certificate SHA-256 digest:
b65847862be6077eb9c83544704448bf971fd67f75d340fb8ca7d53b33b43ed1
```

### 1. Verify APK signature (`apksigner`)
```bash
apksigner verify --print-certs ByeByeDPI-Plus-0.1.0-arm64-v8a.apk
```
Confirm that `Signer #1 certificate SHA-256 digest` matches the fingerprint above.

### 2. Verify file checksum (`SHA256SUMS.txt`)
```bash
sha256sum -c SHA256SUMS.txt
```
On Windows PowerShell:
```powershell
Get-FileHash .\ByeByeDPI-Plus-0.1.0-arm64-v8a.apk -Algorithm SHA256
```

Do not install APKs claiming to be **ByeByeDPI+** if their signing certificate digest does not match.

---

## Privacy & Network Behavior Disclosure

- **Zero telemetry / analytics / ads:** ByeByeDPI+ does not embed Google Analytics, Firebase, Crashlytics, ad SDKs, or any external telemetry endpoints.
- **Local `VpnService`:** The Android VPN interface routes packets strictly to the local loopback engine (`ciadpi` + `hev-socks5-tunnel`) on your own device.
- **Optional external connections (only when enabled or triggered by the user):**
  - **Built-in DoH:** Sends DNS queries over HTTPS to the selected provider (`Cloudflare`, `Google`, `Quad9`, `AdGuard`, or user-specified custom DoH URL).
  - **Smart AI Split-DNS:** Routes DNS queries for configured AI domains only to the selected Smart-DNS or user-specified custom DoH/DoT resolver.
  - **Built-in Telegram Proxy (`tg-ws-proxy-android` / `libtgwsproxy`):** When manually enabled, bridges local MTProto connections (`127.0.0.1:1443`) to Telegram data centers via Cloudflare WebSocket / direct TCP.
  - **Flowseal List Updater:** Fetches public domain lists / `.bin` blobs from `raw.githubusercontent.com/Flowseal/zapret-discord-youtube` only when the user taps the update button.
  - **Strategy Picker:** Sends test HTTPS/UDP probes to public test endpoints only while the user runs the Strategy Picker.
