package com.zaneschepke.wireguardautotunnel.ui.screens.support.license

import android.content.Context
import com.mikepenz.aboutlibraries.Libs
import com.mikepenz.aboutlibraries.entity.Developer
import com.mikepenz.aboutlibraries.entity.Library
import com.mikepenz.aboutlibraries.entity.License
import com.mikepenz.aboutlibraries.entity.Scm
import com.mikepenz.aboutlibraries.util.withContext

fun buildLibsWithAdditionalLibraries(context: Context): Libs {
    val baseLibs = Libs.Builder().withContext(context).build()

    val cleanedBaseLibs =
        baseLibs.libraries.filterNot { library ->
            library.uniqueId.contains("com.github.topjohnwu.libsu", ignoreCase = true) ||
                library.uniqueId.contains("com.github.T8RIN.QuickieExtended", ignoreCase = true)
        }

    val nativeLibraries =
        listOf(
            Library(
                uniqueId = "github.com.wgtunnel:amneziawg-go",
                artifactVersion = "v3.0.0-20261117050704-c3061d2a7be8",
                name = "AmneziaWG Go (Fork)",
                description = "WireGuard implementation with Amnezia obfuscation",
                website = null,
                developers =
                    listOf(
                        Developer(
                            name = "Zane Schepke (Fork Maintainer)",
                            organisationUrl = null,
                        ),
                        Developer(
                            name = "Jason A. Donenfeld (Original WireGuard)",
                            organisationUrl = "https://www.wireguard.com/",
                        ),
                        Developer(
                            name = "Amnezia VPN Team",
                            organisationUrl = "https://amnezia.org/",
                        ),
                    ),
                organization = null,
                scm = Scm(null, null, "https://github.com/wgtunnel/amneziawg-go"),
                licenses =
                    setOf(
                        License(
                            name = "MIT License",
                            url = "https://opensource.org/licenses/MIT",
                            spdxId = "MIT",
                            hash = "mit-license-amneziawg-fork",
                        ),
                    ),
                funding = emptySet(),
                tag = "native",
            ),
            Library(
                uniqueId = "github.com.wgtunnel:wireproxy-awg",
                artifactVersion = "v0.0.0-20261122163714-947d80803970",
                name = "Wireproxy AWG (Fork)",
                description = "WireGuard proxy with Amnezia support",
                website = null,
                developers =
                    listOf(
                        Developer(
                            name = "Zane Schepke (Fork Maintainer)",
                            organisationUrl = null,
                        ),
                        Developer(name = "Artem Russkikh (Original)", organisationUrl = null),
                    ),
                organization = null,
                scm = Scm(null, null, "https://github.com/wgtunnel/wireproxy-awg"),
                licenses =
                    setOf(
                        License(
                            name = "ISC License",
                            url = "https://opensource.org/license/isc-license-txt",
                            spdxId = "ISC",
                            hash = "isc-license-wireproxy-fork",
                        ),
                    ),
                funding = emptySet(),
                tag = "native",
            ),
            Library(
                uniqueId = "github.com.things-go:go-socks5",
                artifactVersion = "v0.1.3",
                name = "go-socks5",
                description = "SOCKS5 proxy server implementation",
                website = "https://github.com/things-go/go-socks5",
                developers = listOf(Developer(name = "Things-go Team", organisationUrl = null)),
                organization = null,
                scm = Scm(null, null, "https://github.com/things-go/go-socks5"),
                licenses =
                    setOf(
                        License(
                            name = "MIT License",
                            url = "https://opensource.org/licenses/MIT",
                            spdxId = "MIT",
                            hash = "mit-license-go-socks5-fork",
                        ),
                    ),
                funding = emptySet(),
                tag = "native",
            ),
            Library(
                uniqueId = "github.com.miekg:dns",
                artifactVersion = "v1.1.73",
                name = "miekg/dns",
                description = "DNS library for Go",
                website = "https://github.com/miekg/dns",
                developers = listOf(Developer(name = "Miek Gieben", organisationUrl = null)),
                organization = null,
                scm = Scm(null, null, "https://github.com/miekg/dns"),
                licenses =
                    setOf(
                        License(
                            name = "BSD 3-Clause \"New\" or \"Revised\" License",
                            url = "https://opensource.org/licenses/BSD-3-Clause",
                            spdxId = "BSD-3-Clause",
                            hash = "bsd3-miekg-dns",
                        ),
                    ),
                funding = emptySet(),
                tag = "go",
            ),
            Library(
                uniqueId = "github.com.heiher:hev-socks5-tunnel",
                artifactVersion = "0428c4e + WG Tunnel Next changes",
                name = "hev-socks5-tunnel",
                description = "High performance SOCKS5 tunnel",
                website = "https://github.com/heiher/hev-socks5-tunnel",
                developers = listOf(Developer(name = "heiher", organisationUrl = null)),
                organization = null,
                scm = Scm(null, null, "https://github.com/heiher/hev-socks5-tunnel"),
                licenses =
                    setOf(
                        License(
                            name = "MIT License",
                            url = "https://opensource.org/licenses/MIT",
                            spdxId = "MIT",
                            hash = "mit-license-hev",
                        ),
                    ),
                funding = emptySet(),
                tag = "native",
            ),
        )

    val bundledNotices = listOf(
        bundledNotice(
            context, "WG Tunnel Next", "GPL-3.0-only", "GNU GPL v3 only", "GPL-3.0-only.txt",
            "Android client and local core. Upstream portions retain their applicable notices.",
        ),
        bundledNotice(
            context, "AmneziaWG tools", "GPL-2.0-only", "GNU GPL v2 only",
            "AmneziaWG-tools-GPL-2.0.txt", "Separate executables libam.so and libam-quick.so (ee0f0a9).",
        ),
        bundledNotice(
            context, "AmneziaWG tools netlink", "LGPL-2.1-or-later", "GNU LGPL v2.1 or later",
            "AmneziaWG-tools-netlink-LGPL-2.1.txt", "Minimized libmnl code in the am executable.",
        ),
        bundledNotice(
            context, "Inter", "OFL-1.1", "SIL Open Font License 1.1", "Inter-OFL-1.1.txt",
            "Typeface by the Inter Project Authors.",
        ),
    )
    val additionalLibraries =
        listOf(
            Library(
                uniqueId = "com.github.T8RIN.QuickieExtended:quickie-foss",
                artifactVersion = "1.19.0",
                name = "QuickieFoss",
                description = "Camera QR code scanner",
                website = "https://github.com/T8RIN/QuickieExtended",
                developers = listOf(Developer(name = "Thomas Wirth", null), Developer(name = "T8RIN", null)),
                organization = null,
                scm = Scm(null, null, "https://github.com/T8RIN/QuickieExtended"),
                licenses =
                    setOf(
                        License(
                            name = "MIT License",
                            url = "https://opensource.org/licenses/MIT",
                            spdxId = "MIT",
                            hash = "mit-quickie",
                        ),
                    ),
                funding = emptySet(),
                tag = "ui",
            ),
            Library(
                uniqueId = "com.github.topjohnwu.libsu:core",
                artifactVersion = "6.0.0",
                name = "libsu",
                description = "Root shell library for Android",
                website = "https://github.com/topjohnwu/libsu",
                developers = listOf(Developer(name = "topjohnwu", null)),
                organization = null,
                scm = Scm(null, null, "https://github.com/topjohnwu/libsu"),
                licenses =
                    setOf(
                        License(
                            name = "Apache License 2.0",
                            url = "https://www.apache.org/licenses/LICENSE-2.0",
                            spdxId = "Apache-2.0",
                            hash = "apache-2-libsu",
                        ),
                    ),
                funding = emptySet(),
                tag = "system",
            ),
        )

    return Libs(
        libraries =
            (cleanedBaseLibs + nativeLibraries + bundledNotices + additionalLibraries).sortedBy {
                it.name.lowercase()
            },
        licenses =
            baseLibs.licenses +
                nativeLibraries.flatMap { it.licenses } +
                bundledNotices.flatMap { it.licenses } +
                additionalLibraries.flatMap { it.licenses },
    )
}

private fun bundledNotice(
    context: Context,
    name: String,
    spdx: String,
    licenseName: String,
    asset: String,
    description: String,
): Library = Library(
    uniqueId = "wgtunnel-next:$asset",
    artifactVersion = null,
    name = name,
    description = description,
    website = null,
    developers = emptyList(),
    organization = null,
    scm = null,
    licenses = setOf(
        License(
            name = licenseName,
            url = null,
            spdxId = spdx,
            licenseContent = context.assets.open(asset).bufferedReader().use { it.readText() },
            hash = asset,
        ),
    ),
    funding = emptySet(),
    tag = "notice",
)
