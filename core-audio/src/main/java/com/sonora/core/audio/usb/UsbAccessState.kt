package com.sonora.core.audio.usb

import java.util.Locale

/** A device is granted only after Android confirms the current attachment. */
sealed class UsbAccessState(
    val deviceLabel: String, val vidPid: String, val message: String, val canRetry: Boolean = false,
) {
    data object NoDevice : UsbAccessState("", "", "No USB DAC")
    class PermissionRequired(label: String, id: String) : UsbAccessState(label, id, "Permission required", true)
    class PermissionDenied(label: String, id: String) : UsbAccessState(label, id, "Permission denied", true)
    class GrantedStandby(label: String, id: String) : UsbAccessState(label, id, "Granted · Standby")
    class Active(label: String, id: String) : UsbAccessState(label, id, "Active")
    class Switching(label: String, id: String) : UsbAccessState(label, id, "Switching")
    class Error(val code: String, message: String, canRetry: Boolean, label: String = "", id: String = "") :
        UsbAccessState(label, id, message, canRetry)
}

internal fun usbAccessState(devices: List<UsbAudioDeviceInfo>, status: DirectUsbStatus): UsbAccessState {
    val outputs = devices.filter { it.playbackAttached }
    val device = outputs.firstOrNull { status.busy && it.attachmentId == status.attachmentId }
        ?: outputs.singleOrNull { it.hasPermission } ?: outputs.singleOrNull()
        ?: return if (outputs.isEmpty()) UsbAccessState.NoDevice
            else UsbAccessState.Error("multiple", "Connect one USB DAC at a time", false)
    val label = device.product?.takeIf { it.isNotBlank() } ?: device.displayName
    val id = String.format(Locale.ROOT, "%04X:%04X", device.vendorId, device.productId)
    return when {
        status.switching || status.busy && !status.active || device.read == UsbDescriptorRead.WaitingForPermission ->
            UsbAccessState.Switching(label, id)
        status.active && status.enabled && status.attachmentId == device.attachmentId && device.hasPermission -> UsbAccessState.Active(label, id)
        device.read == UsbDescriptorRead.Denied -> UsbAccessState.PermissionDenied(label, id)
        !device.hasPermission -> UsbAccessState.PermissionRequired(label, id)
        device.read == UsbDescriptorRead.Reading -> UsbAccessState.Switching(label, id)
        status.failure != null && status.attachmentId == device.attachmentId ->
            UsbAccessState.Error("transport", status.failure, !status.reconnect, label, id)
        device.read !is UsbDescriptorRead.Ready ->
            UsbAccessState.Error("descriptor", "USB descriptors unavailable · run Probe in Raw", true, label, id)
        else -> UsbAccessState.GrantedStandby(label, id)
    }
}

internal fun DirectUsbStatus.canSwitch(to: Boolean): Boolean =
    enabled != to && !switching && (!busy || active)
