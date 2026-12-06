# WG Tunnel Next privacy policy draft

WG Tunnel Next is a VPN client for Android. It uses tunnel settings and routing rules you configure. Your VPN provider, DNS provider, DAT sources and other destinations handle the requests they receive under their own privacy policies.

## Data on your device

Tunnel configurations can contain private keys, endpoint addresses and DNS settings. The app keeps configurations, preferences and routing profiles in its Android app storage using Room and DataStore. DAT files, their version history and associated routing state are kept locally. Android automatic app backup is disabled. Features such as split tunneling and Wi-Fi auto-tunnel use information about installed apps or networks as needed for those settings.

You can export configurations, profiles, backups and logs. A configuration export can contain a tunnel private key. A password-protected backup encrypts the database entry. The backup manifest remains readable, and the archive does not include DAT files. Exported files remain where you save them until you delete them. Uninstalling or clearing app data removes the app’s local copy.

## What connects to the network

- When a tunnel runs, the app communicates with the configured WireGuard or AmneziaWG peer. Geo Routing can send traffic to the peer or directly through the current network according to the active policy. Destination services may see the VPN exit address or the direct connection's address.
- System DNS and the resolvers you configure may receive DNS lookups, depending on the active DNS mode and routing policy. Enabled connectivity checks can also contact the destination configured for the tunnel. User-configured shell hooks can contact destinations selected by those commands.
- Importing a tunnel from a link contacts the URL you confirm. A DAT download or periodic DAT check contacts the configured HTTPS host and any permitted HTTPS redirect. The host can see the connection address and normal request metadata. You can disable DAT auto-update per database.
- Opening a help or issue link transfers control to a browser or another app. Sharing a backup or log sends the file to the destination you choose.

The Next release and Geo Candidate configurations disable the built-in APK updater. The release code and dependency review found no telemetry or crash-reporting upload configured for those variants. Network calls for the features above can still expose information to their destinations.

## Diagnostics

Diagnostic logs are kept in a rotating directory inside the app. They can reveal timestamps, software versions, network or endpoint details and error context. You can clear the logs or export them. Check the contents before sending logs or configuration files to someone else.

Geo Routing applies while Android’s VPN capture is active. OS lifecycle changes or TUN recreation can interrupt capture. [Supported configurations and limits](README.md#geo-routing).

## Contact

For privacy questions, use the support contact shown in the app.
