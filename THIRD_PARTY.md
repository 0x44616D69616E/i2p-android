# Third-party software

| Component | Used by | License |
|---|---|---|
| [i2pd](https://github.com/PurpleI2P/i2pd) 3.0.0 (Android binaries from [i2pd-android](https://github.com/PurpleI2P/i2pd-android)) | Umbra, Hush, Shadowboard | BSD 3-Clause |
| OpenSSL, statically linked into i2pd | Umbra, Hush, Shadowboard | Apache License 2.0 |
| [GeckoView](https://mozilla.github.io/geckoview/) 162 | Veil | Mozilla Public License 2.0 |
| [Bouncy Castle](https://www.bouncycastle.org/) 1.87 | Hush | Bouncy Castle License (MIT) |
| [ZXing](https://github.com/zxing/zxing) 3.5.3 | Hush, Shadowboard | Apache License 2.0 |
| AndroidX libraries required by GeckoView | Veil | Apache License 2.0 |
| Kotlin standard library and kotlinx.coroutines | All | Apache License 2.0 |

Each app shows these notices under **Settings › About**. The i2pd binaries are downloaded at build time by `tools/prepare-router.sh` from a pinned release and verified against a pinned SHA-256 before packaging.
