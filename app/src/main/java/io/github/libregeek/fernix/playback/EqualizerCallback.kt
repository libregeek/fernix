// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.libregeek.fernix.playback

import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** Lets controllers of the session read and change the equalizer, which only the service can reach. */
@OptIn(markerClass = [UnstableApi::class])
class EqualizerCallback(private val engine: EqualizerEngine) : MediaSession.Callback {

    override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
        val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
            .apply { EqualizerCommands.ALL.forEach { add(SessionCommand(it, Bundle.EMPTY)) } }
            .build()
        val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(commands)
        // What the notification controller may do is what the system's media session shows. Without the timeline
        // the system session carries no queue: Bluetooth (AVRCP) re-reads a published queue on every callback, and
        // with a queue of thousands of tracks that stalled its main thread for minutes, until the Bluetooth service
        // was killed. The app's own controller keeps the timeline, so the Queue screen is unaffected.
        if (session.isMediaNotificationController(controller)) {
            result.setAvailablePlayerCommands(
                MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                    .remove(Player.COMMAND_GET_TIMELINE)
                    .build(),
            )
        }
        return result.build()
    }

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> {
        when (customCommand.customAction) {
            EqualizerCommands.GET -> Unit
            EqualizerCommands.SET_ENABLED -> engine.setEnabled(args.getBoolean(EqualizerCommands.ARG_ENABLED))
            EqualizerCommands.SET_BAND ->
                engine.setBandLevel(args.getInt(EqualizerCommands.ARG_BAND), args.getInt(EqualizerCommands.ARG_LEVEL))
            EqualizerCommands.USE_PRESET -> engine.usePreset(args.getInt(EqualizerCommands.ARG_PRESET))
            EqualizerCommands.RESET -> engine.reset()
            else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        }
        val state = engine.state()
            ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, state.toBundle()))
    }
}
