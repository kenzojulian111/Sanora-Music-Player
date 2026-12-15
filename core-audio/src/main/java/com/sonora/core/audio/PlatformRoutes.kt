package com.sonora.core.audio

import android.media.AudioDeviceInfo
import android.media.AudioManager

internal fun AudioDeviceInfo.toRouteDevice() = RouteDevice(
    id, type, productName.toString(), sampleRates.sorted(), encodings.sorted(), channelCounts.toList(), isSink, isSource,
)

internal fun AudioManager.routeInfo() = PlatformRouteInfo(
    devices = getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.toRouteDevice() },
    primaryRateHint = getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()?.takeIf { it > 0 },
)
