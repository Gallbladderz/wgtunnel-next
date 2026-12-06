# WG Tunnel Next

<img src="assets/logo.svg" width="72" alt="WG Tunnel Next">

WG Tunnel Next is an Android client for WireGuard and AmneziaWG, based on WG Tunnel by Zane Schepke. It supports standard VPN tunnels, on-demand connections, per-app split tunneling and optional Geo Routing. Android 8 or later is required. Geo Routing requires Android 10 or later.

[GitHub releases](https://github.com/Gallbladderz/wgtunnel-next/releases) · [Documentation](https://gallbladderz.github.io/wgtunnel-next/) · [Документация](https://gallbladderz.github.io/wgtunnel-next/ru/)

## Geo Routing

1. Open the **Geo Routing** tab and select **Databases**. Import a GeoIP or Geosite DAT or add an HTTPS source. The APK contains no DAT files.
2. Open **Profiles** and add rules. Rules support GeoIP, Geosite, IP, CIDR, full domain, suffix, keyword and regular expression. Select **VPN**, **DIRECT** or **BLOCK**, set a default action and review the unknown-domain policy. The first enabled match wins. Geosite rules support required and excluded attributes.
3. In the tunnel's **Geo Routing** settings, assign and enable the profile. Start the tunnel or use **Apply** to update the running session. **Diagnostics** shows the active revision. An active profile can still have an unreachable peer.
4. Database history supports version selection and rollback. Periodic HTTPS checks are configured per database. A running session keeps its DAT snapshot until Apply or the next start. After restore, import or remap any DAT files referenced by the profile.

Geo Routing requires VPN mode, one peer and full IPv4 and IPv6 AllowedIPs (`0.0.0.0/0` and `::/0`). Multihop, multiple peers, partial AllowedIPs, Strict Split with app rules, proxy mode, in-app Lockdown and Android Always-on or Lockdown are outside the supported Geo configurations. Private DNS Strict is unsupported for system FakeIP lookup. In-app DNS over HTTPS or TLS may bypass domain classification. Local and Split DNS depend on the physical resolver. IPv6 DIRECT needs a working IPv6 underlay. IPv6-only/NAT64 support is unverified. Geo Routing applies its policy while the supported VPN capture is alive. Process death and TUN recreation can interrupt capture.

HTTPS DAT downloads require a public destination and valid TLS. The active routing policy can block a download. Failed updates preserve the working version. DAT publishers set their own terms. [V2Fly GeoIP](https://github.com/v2fly/geoip), [V2Fly Geosite](https://github.com/v2fly/domain-list-community), [Xray DAT](https://github.com/XTLS/Xray-rules-dat).

## Build from source

Use Linux with JDK 21, Android SDK Platform 37.1 and Platform 37, Build Tools 37.0.0, NDK 28.2.13676358, CMake 3.22.1, Git, Make, curl, unzip, flock and Python 3. Set `ANDROID_HOME` to your Android SDK. Set `JAVA_HOME` to your JDK 21 installation.

~~~sh
git clone https://github.com/Gallbladderz/wgtunnel-next.git android
git -C android checkout v1.0.0-beta.1
git clone https://github.com/Gallbladderz/wgtunnel-next-core.git core
git -C core checkout "$(cat android/core-revision.txt)"
git -C core submodule update --init --recursive
bash android/scripts/build-local-core-apk.sh --next-release "$PWD"
~~~

The script verifies the pinned Core commit, the four Gradle substitutions, and the 24 native code comparisons. It assembles `NextRelease`, with R8 and release native artifacts. The universal APK contains arm64-v8a, armeabi-v7a, x86 and x86_64. ARM64 and ARMv7 have separate APKs. The package is `com.gallbladderz.wgtunnelnext` and the first beta uses version code `51001`. The app checks this repository's GitHub Releases and opens the matching release in a browser. The installed version determines whether prereleases are offered.

The build is unsigned by default. To sign it with your existing keystore, supply `KEY_STORE_PATH`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS` and `SIGNING_KEY_PASSWORD` through your local signing environment. Android accepts an in-place update with the same package and signing certificate (or supported rotation lineage) and a version code at least as high as the installed version. For the isolated test-signed `FdroidGeoCandidate`, use `bash android/scripts/build-local-core-apk.sh --geo-candidate "$PWD"`. Its package is `com.zaneschepke.wireguardautotunnel.georc`.

With a different application ID, export a password-protected backup from the old installation and restore it in the new one. Exporting individual tunnel configurations or routing profiles is also possible. DAT contents are outside the backup. Import or download DAT again and remap references as needed. Review the VPN permission, Always-on configuration and active profile before starting the new installation.

The manual GitHub build workflow accepts a core repository and a full commit SHA. It produces unsigned workflow artifacts and resolves the four core modules from the adjacent checkout.

## License and privacy

The WG Tunnel Next application and core derivative are distributed under [GPL-3.0-only](LICENSE). Upstream notices, separately licensed executables and bundled assets are documented in [LICENSES](LICENSES/README.md), along with instructions for obtaining matching source. The [privacy policy draft](PRIVACY.md) describes the client’s storage and network activity.

## Acknowledgements

WG Tunnel Next builds on WG Tunnel by Zane Schepke and its contributors. The native stack includes work by WireGuard LLC and Jason A. Donenfeld, the Amnezia VPN team, Heiher and the HEV contributors, and other authors credited in the applicable notices. [WG Tunnel Android](https://github.com/wgtunnel/android) · [WG Tunnel Core](https://github.com/wgtunnel/core).

Upstream translation contributors include Zane Schepke (zaneschepke), Gustavo Rocha (gustvroch), Marco Martinelli (martinellimarco), Petr Sedl (Pida88), HIDE (sosboy-san), CyanWolf (cyanwolfg), Evan Huang (EvanTechDev), Ali Saeedi (alis36), 그냥기여자 (justcontributor), Den (tehb29), ron (zlronron159), Philip (ppac), Ufuk Baser (ufukart), Dariusz (darbrzozo). Thank you to everyone who contributed translations, testing, bug reports, code or documentation, and to JetBrains for supporting open-source developers.

## Contributing

Run `./gradlew formatCheck` before submitting changes. Link any matching core changes when a build depends on them.
