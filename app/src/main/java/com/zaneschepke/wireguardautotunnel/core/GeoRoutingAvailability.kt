package com.zaneschepke.wireguardautotunnel.core

import android.os.Build
import com.zaneschepke.wireguardautotunnel.BuildConfig

internal val geoRoutingAvailable: Boolean
    get() = BuildConfig.GEO_ROUTING_ENABLED && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
