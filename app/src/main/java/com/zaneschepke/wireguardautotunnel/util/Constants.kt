package com.zaneschepke.wireguardautotunnel.util

object Constants {
    const val BASE_LOG_FILE_NAME = "wg_tunnel_logs"

    const val VPN_SETTINGS_PACKAGE = "android.net.vpn.SETTINGS"
    const val SPECIAL_USE_SERVICE_TYPE_ID = 1 shl 30

    const val RELEASE_REPOSITORY_OWNER = "Gallbladderz"
    const val RELEASE_REPOSITORY_NAME = "wgtunnel-next"
    private const val PROJECT_URL =
        "https://github.com/$RELEASE_REPOSITORY_OWNER/$RELEASE_REPOSITORY_NAME"
    const val ISSUES_URL = "$PROJECT_URL/issues"
    const val RELEASES_URL = "$PROJECT_URL/releases"
    const val UPSTREAM_URL = "https://github.com/wgtunnel/android"
    const val SUPPORT_EMAIL_URI = "mailto:emacspinky@posteo.org"

    const val FDROID_FLAVOR = "fdroid"
    const val GOOGLE_PLAY_FLAVOR = "google"
    const val NEXT_FLAVOR = "next"
    const val DOCUMENTATION_URL = "https://gallbladderz.github.io/wgtunnel-next/"
}
