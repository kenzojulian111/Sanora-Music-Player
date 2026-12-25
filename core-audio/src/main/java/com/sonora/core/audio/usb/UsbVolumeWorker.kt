package com.sonora.core.audio.usb

import com.sonora.core.audio.NativeEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

private const val DIGITAL_MUTE = -1000 // kUsbMute in usb_music_renderer.h
internal fun UsbVolumeState.trim(): Int = if (muted) DIGITAL_MUTE else softwareDb.toInt()

internal sealed interface VolumeCommand {
    data class Absolute(val step: Int) : VolumeCommand
    data class Relative(val delta: Int) : VolumeCommand
    data class Mute(val enabled: Boolean?) : VolumeCommand
    data object Refresh : VolumeCommand
}

/** Relative commands apply to the last verified position, never to a cached system volume. */
internal fun UsbVolumeState.target(command: VolumeCommand, beforeMute: Int): Int? = when (command) {
    is VolumeCommand.Absolute -> command.step.coerceIn(0, UsbVolumeState.MAX_STEP)
    is VolumeCommand.Relative -> (step + command.delta.coerceIn(-1, 1)).coerceIn(0, UsbVolumeState.MAX_STEP)
    is VolumeCommand.Mute -> if (command.enabled ?: !muted) 0 else if (muted)
        beforeMute.coerceIn(1, UsbVolumeState.START_STEP) else step
    VolumeCommand.Refresh -> null
}

internal fun UsbVolumeState.needsFade(step: Int) = hardwareVerified && step != this.step

// Control plane only. Bound the backlog to two taps, discard stale raises on a reduction,
// and preserve a pending mute across a failed readback. The URB loop never touches this queue.
internal class VolumeRequests {
    private val pending = ArrayDeque<VolumeCommand>(2)
    private fun VolumeCommand.mutes() = this is VolumeCommand.Mute && enabled != false ||
        this is VolumeCommand.Absolute && step <= 0

    @Synchronized fun offer(command: VolumeCommand) {
        when {
            command.mutes() -> pending.clear()
            pending.any { it.mutes() } -> return
            command == VolumeCommand.Refresh && pending.isNotEmpty() -> return
            command is VolumeCommand.Absolute -> pending.clear()
            command is VolumeCommand.Relative && command.delta < 0 -> pending.removeAll {
                it !is VolumeCommand.Relative || it.delta > 0
            }
            else -> pending.remove(VolumeCommand.Refresh)
        }
        if (pending.size < 2) pending.addLast(command)
    }

    @Synchronized fun poll(): VolumeCommand? = pending.removeFirstOrNull()
    @Synchronized fun failedVerification() {
        val silence = pending.any { it.mutes() }
        pending.clear()
        if (silence) pending.addLast(VolumeCommand.Mute(true))
    }
    @Synchronized fun mutePending() = pending.any { it.mutes() }
}

/** One control coroutine per USB lease, separate from both the UI and the native URB thread. */
internal class UsbVolumeWorker(private val id: Long, private val session: UsbMusicSession) {
    private val requests = VolumeRequests()
    private val wakeup = Channel<Unit>(Channel.CONFLATED)
    private var beforeMute = UsbVolumeState.START_STEP
    private val job = CoroutineScope(Dispatchers.IO).launch {
        try {
            for (signal in wakeup) {
                val cmd = requests.poll() ?: continue
                wakeup.trySend(Unit) // Also service a second tap that arrived while waiting for silence.
                if (!DirectUsbRuntime.running(id)) break
                val old = session.volume
                val step = old.target(cmd, beforeMute)
                if (step == old.step && cmd !is VolumeCommand.Relative) continue
                if (step == 0 && old.step > 0) beforeMute = old.step
                if (step != null && old.needsFade(step)) {
                    // Wait for actual completions, never assume a wall-clock sleep drained
                    // the entire configured queue and the software ramp.
                    NativeEngine.usbMusicGain(DIGITAL_MUTE)
                    val snapshot = NativeEngine.usbToneStats()
                    val start = snapshot[2]
                    val needed = snapshot.muteDrainSlots()
                    val quiet = withTimeoutOrNull(450) {
                        while (NativeEngine.usbToneStats()[2] - start < needed) delay(5)
                        true
                    } == true
                    if (!DirectUsbRuntime.running(id)) break
                    if (!quiet) {
                        // No verified silence. Do not touch hardware or restore a louder SW gain.
                        error("USB silence not confirmed")
                    }
                }
                if (!DirectUsbRuntime.running(id)) break
                val actual = when {
                    step == null || step == old.step -> session.refreshVolume()
                    requests.mutePending() -> continue // Remain silent until the queued mute is applied.
                    else -> session.changeVolume(step)
                }
                if (old.hardwareVerified && !actual.hardwareVerified || actual.fallbackReason != null &&
                    actual.fallbackReason != old.fallbackReason) requests.failedVerification()
                if (!DirectUsbRuntime.running(id)) break
                NativeEngine.usbMusicGain(if (requests.mutePending()) DIGITAL_MUTE else actual.trim())
                DirectUsbRuntime.volumeChanged(id, actual)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Lost permission, unexpected positive gain or a broken control path.
            NativeEngine.usbMusicGain(DIGITAL_MUTE)
            DirectUsbRuntime.volumeChanged(id, UsbVolumeState(muted = true, step = 0, hardwareRequested = session.volume.hardwareRequested,
                fallbackReason = "Volume control failed · Stop and retry"))
        }
    }

    private fun send(command: VolumeCommand) {
        requests.offer(command)
        wakeup.trySend(Unit)
    }
    fun set(step: Int) = send(VolumeCommand.Absolute(step))
    fun adjust(delta: Int) = send(VolumeCommand.Relative(delta))
    fun mute(value: Boolean?) = send(VolumeCommand.Mute(value))
    fun refresh() = send(VolumeCommand.Refresh)

    // Worker teardown only. The FD stays owned until any outstanding control transfer returns.
    fun endControls() = session.endControls()

    fun close() {
        endControls()
        wakeup.cancel()
        runBlocking { job.cancelAndJoin() }
    }
}
