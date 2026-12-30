package dev.lazyremote.client

import dev.lazyremote.protocol.KeyframeRequest
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.VideoPause
import dev.lazyremote.protocol.VideoResume

/**
 * Who paused the video, and what the host has to be told so that it follows. Each function returns the messages to
 * send, in order.
 *
 * What the user pauses stays paused until the user resumes it, even if the connection drops: the host starts every
 * connection sending video, so it is asked again. That waits for the first image of the connection, or the screen would
 * have nothing to show.
 */
class PauseControl {
    private var byUser = false
    private var connected = false

    /** What the host does on this connection, once it reads what was sent. */
    private var hostPaused = false

    /** Whether this connection already put an image on the screen. */
    private var hasImage = false

    /** The app is in background, where nobody sees the video. */
    var inBackground = false
        private set

    /** What the session screen shows. */
    val paused: Boolean get() = byUser || inBackground

    /** The user tapped "Pausar vídeo" or "Retomar vídeo". */
    fun toggle(): List<Message> {
        byUser = !byUser
        return update()
    }

    fun onBackground(): List<Message> {
        inBackground = true
        return update()
    }

    fun onForeground(): List<Message> {
        inBackground = false
        val messages = update()
        return if (messages.isEmpty()) messages else messages + KeyframeRequest
    }

    /** A connection was accepted. A new session, as opposed to a [resumed] one, starts with the video running. */
    fun onConnected(resumed: Boolean): List<Message> {
        byUser = byUser && resumed
        connected = true
        hostPaused = false
        hasImage = false
        return update()
    }

    fun onDisconnected() {
        connected = false
    }

    /** An image of this connection is on the screen. */
    fun onImage(): List<Message> {
        hasImage = true
        return update()
    }

    private fun update(): List<Message> {
        val pause = inBackground || (byUser && hasImage)
        if (!connected || pause == hostPaused) return emptyList()
        hostPaused = pause
        return listOf(if (pause) VideoPause else VideoResume)
    }
}
