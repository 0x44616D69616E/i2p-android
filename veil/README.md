<div align="center">
  <img src="src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="96" alt="" />
  <h1>Veil</h1>
  <p>Private browsing for I2P sites</p>
</div>

<!-- downloads:start -->
<p align="center"><a href="https://github.com/0x44616D69616E/i2p-android/releases/download/v1.0.1/Veil-v1.0.1.apk"><strong>Download Veil v1.0.1</strong></a><br /><sub>For most phones. Older 32-bit phones: <a href="https://github.com/0x44616D69616E/i2p-android/releases/download/v1.0.1/Veil-v1.0.1-armeabi-v7a.apk">armeabi-v7a</a></sub></p>
<!-- downloads:end -->

Veil is a GeckoView browser that only ever connects through [Umbra](../umbra). It will not load anything unless Umbra's guard is at Maximum protection, so a misconfiguration cannot leak a page request onto the ordinary internet.

## Getting started

1. Install [Umbra](../umbra), choose the **All apps** or **Veil** profile and connect with **Maximum** protection, the default.
2. Open Veil and enter an address. Base32 addresses (`….b32.i2p`) work out of the box. For readable `.i2p` names, turn on the address book in Umbra's advanced settings.

## Privacy defaults

| Setting | Default |
|---|---|
| JavaScript | Off |
| Cookies | Blocked |
| WebGL, WebRTC, service workers, site storage, web fonts, autoplay | Off |
| Resist fingerprinting | On |
| Base32 addresses only | On |
| Keep browsing data | Off: everything is cleared when the app restarts |
| Clearnet through outproxy | Off |
| Screenshots | Blocked |

Turn features on under **Privacy settings** in the menu, and only for sites that need them. Changes to engine features apply after Veil restarts its engine, which it offers to do right away.

**New identity** closes all tabs, erases browsing data and asks Umbra for a fresh I2P destination.

## Outproxy

With **Clearnet through outproxy**, ordinary websites load through an I2P exit configured in Umbra. The exit operator can see which sites you visit and any unencrypted content. Turn on **HTTPS only** if you use it.

## Downloads

Veil asks before every download and saves files to **Downloads/Veil**.

See the suite's [security overview](../SECURITY.md).
