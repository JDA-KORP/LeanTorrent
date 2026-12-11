# LeanTorrent Privacy Policy

**Effective Date:** December 10, 2026  
**Package:** `com.iniquity.leantorrent`

## 1. Zero Data Collection & Zero Telemetry
LeanTorrent is designed from the ground up with zero telemetry. The app:
- Collects **no** personal information, device identifiers, IP logs, usage analytics, or crash reports.
- Contains **no** third-party analytics SDKs, crash-reporting SDKs, advertising networks, or built-in torrent search/indexing scrapers.

## 2. On-Device Storage & Network Activity
- All torrent metadata, `.resume` state files, and app preferences (`EnginePreferences`) are stored strictly on your device.
- BitTorrent peer-to-peer traffic (DHT, LSD, PEX, and tracker/peer connections) occurs directly between your device and the peers/trackers specified in the torrents you add. LeanTorrent operates no intermediate servers and logs no transfer history.
- If you configure the **VPN Kill-Switch (`outgoing_interfaces`)** setting (for example, `tun0`), libtorrent4j restricts outgoing traffic to that interface directly on-device.

## 3. Storage Access
- LeanTorrent uses app-scoped media storage (`Android/media/com.iniquity.leantorrent/Downloads`) and Android's Storage Access Framework (`ACTION_OPEN_DOCUMENT` / `ACTION_OPEN_DOCUMENT_TREE`) so you retain full control over accessed files without broad storage permissions.

## 4. Optional In-App Purchase
- If you choose to unlock **LeanTorrent Pro** (`leantorrent_pro`), the transaction is processed directly by Google Play Billing. LeanTorrent verifies the purchase signature locally on-device and receives no payment or personal account details.

## 5. Contact
For privacy questions, please open an issue on the project repository.
