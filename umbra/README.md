<div align="center">
  <img src="src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="96" alt="" />
  <h1>Umbra</h1>
  <p>I2P router and VPN guard for Android</p>
</div>

<!-- downloads:start -->
<p align="center"><a href="https://github.com/0x44616D69616E/i2p-android/releases/download/v1.0.1/Umbra-v1.0.1.apk"><strong>Download Umbra v1.0.1</strong></a></p>
<!-- downloads:end -->

Umbra runs the [i2pd](https://i2pd.website) router on your phone and shares it with [Hush](../hush), [Veil](../veil) and [Shadowboard](../shadowboard). Its VPN guard keeps those apps off the ordinary internet, so they can only talk through I2P.

## Getting started

1. Install Umbra and the suite apps you want.
2. Open Umbra, choose a **profile** (All apps, Hush, Veil, Shadowboard or Custom) and tap **Connect**. Accept Android's VPN request.
3. For **Maximum** protection, turn on **Always-on VPN** and **Block connections without VPN** for Umbra. Umbra shows a button that opens the right system screen.
4. Wait until the status reads **Protected**. Building the first tunnels takes a minute or two on a fresh install.

## Protection levels

| Level | What happens |
|---|---|
| **Maximum** (default) | Always-on VPN with lockdown. Protected apps can only reach I2P. Other apps have no internet while Umbra runs. Veil requires this level. |
| **Standard** | Always-on VPN without lockdown. Protected apps can only reach I2P; other apps keep their connection. |
| **Router only** | No VPN. For advanced uses such as hosting services. Veil does not work in this mode. |

Other apps lose internet under Maximum protection by design. Disconnect Umbra, or open **Settings › No internet in other apps?**, to restore it.

## Settings

- **Profile and protection** chooses which interfaces run and which apps are guarded.
- **Advanced router settings** exposes i2pd's options: interfaces and ports, tunnel lengths and counts, transit, transports, reseeding, address book, outproxy and custom tunnels. Every value is validated before it is applied. **Post-quantum encryption** is on by default. Changes apply to the Custom profile.
- **Import or export**, on the advanced settings screen, copies the configuration as text. The I2PControl password is never exported.
- **Check reachability automatically** periodically confirms that tunnels reach the I2P network.
- **Diagnostics** shows the VPN guard state, traffic, open interfaces and the router log.

## Privacy notes

- All interfaces listen on loopback only, on random ports chosen at each start.
- Transit, UPnP, floodfill and published transports are off by default. Turning them on helps the network but makes your router more visible.
- The router log can contain network details. Share it only when needed.

See the suite's [security overview](../SECURITY.md) and [architecture notes](../docs/ARCHITECTURE.md).
