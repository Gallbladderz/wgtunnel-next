# WG Tunnel Next licenses

The Android and core derivative is offered under GPL-3.0-only. The upstream WG Tunnel Android and WG Tunnel Core source retains its MIT notices. The separate GPLv2 executables, font, and other dependencies retain their respective licenses and attributions.

| Component | Release provenance and terms |
| --- | --- |
| WG Tunnel Android / Core | Zane Schepke and contributors. See the upstream MIT copyright notices in this directory. |
| AmneziaWG-Go | The Android JNI library includes MIT-licensed code from the replacement module `github.com/wgtunnel/amneziawg-go/v3` at `v3.0.0-20261117050704-c3061d2a7be8`, derived from WireGuard-Go. The Go module notices preserve the WireGuard LLC notice. |
| AmneziaWG-tools | `libam.so` and `libam-quick.so` are separately packaged Android PIE executables from `ee0f0a9aa34ff0a0da4b3433b9512781cfe02843`. This distribution carries the GPLv2 text. Individual files include GPLv2-only, GPLv2-or-MIT, MIT and other notices. The minimized libmnl code in `libam.so` carries LGPL-2.1-or-later. See the pinned tree for per-file terms. |
| WireGuard-Go / wireguard-tools | The Android build uses WireGuard-derived MIT Go code through AmneziaWG-Go, and WireGuard-tools-derived code through AmneziaWG-tools. There is no separate standalone upstream WireGuard-Go or wireguard-tools revision or APK binary in this build. |
| HEV Tunnel / SOCKS Core | MIT. See the pinned [HEV Tunnel](https://github.com/Gallbladderz/hev-socks5-tunnel/tree/a46a1a199ab4bcccf07eba797de5ceb00834aaf4) and [SOCKS core](https://github.com/Gallbladderz/hev-socks5-core/tree/5c2f19ccf5f16cd9ba3a8838cd770e61d44ca95d) trees. The shared HEV library compiles the nested SOCKS core. |
| HEV Task System / lwIP / YAML | Statically linked into HEV. HEV Task System `328f35d903221b51811b3d02b277d665dfbdc75f` under MIT. lwIP `2a11c14c7a32887af25a034e82ef18b0b12076ac` under BSD-3-Clause. HEV YAML `efa36117a8646d26d12b58e05bac472d7854a70d` under MIT, derived from LibYAML. Both YAML notices are included. |
| Go, gVisor and Go modules | Go 1.27.0 uses the Go BSD-3-Clause terms. gVisor `573d5e7127a8` is Apache-2.0. The Android dependency notices include the versions actually used and upstream license text, including ISC for the wireproxy-awg fork. |
| Android and third-party libraries | See the Gradle dependency catalog and the Licenses screen. AndroidX, Compose, Material and other third-party code retain applicable licenses. QuickieExtended 1.19.0 is MIT and libsu 6.0.0 is Apache-2.0 according to their tagged source license files. Tailscale-derived components and the Curve25519 parser retain their notices in Core. |
| Inter | Inter Project Authors and Rasmus Andersson. The bundled font reports version `4.001`, commit `66647c0bb`, and SIL OFL 1.1. |
| App assets | The WG Tunnel Next launcher, banner, notification, and empty-state mark are original project artwork. Material icons use Apache-2.0. |

## Matching source for distributed binaries

Use the source revision manifest accompanying the APK. Clone the recorded Android and Core revisions and run recursive checkout as described in the [build instructions](../README.md#build-from-source). The pinned Core tree contains the HEV and AmneziaWG-tools gitlinks, and HEV Tunnel contains its own dependency gitlinks. Retain the Go module files, toolchain patches, Gradle wrappers, Gradle scripts, CMake and NDK build files.

For `libam.so` and `libam-quick.so`, include the exact AmneziaWG-tools tree, its copyright and license files, and the Android build integration from `core/backend/native/android/CMakeLists.txt` and `core/backend-android-jni/build.gradle.kts`. The CMake targets use the NDK to create separately executable Android PIE binaries. The pinned checkout can be obtained from [AmneziaWG-tools at ee0f0a9](https://github.com/amnezia-vpn/amneziawg-tools/tree/ee0f0a9aa34ff0a0da4b3433b9512781cfe02843). Include the LGPL netlink source with the executable source so recipients can rebuild it.

For online binary distribution, make corresponding sources available alongside the APK and identify them from the APK release entry. Keep the notices for each separately licensed executable intact. The binary and source packages use the same release revision manifest. Keys, user data and DAT files are outside the source archive.
