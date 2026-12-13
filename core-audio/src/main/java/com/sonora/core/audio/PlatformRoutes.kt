package com.sonora.core.audio

import android.media.AudioManager

internal fun AudioManager.routeInfo() = PlatformRouteInfo(
    devices = getDevices(AudioManager.GET_DEVICES_OUTPUTS).map {
        RouteDevice(it.id, it.type, it.productName.toString(), it.sampleRates.toList(), it.encodings.toList(), it.channelCounts.toList())
    },
    primaryRateHint = getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()?.takeIf { it > 0 },
)
