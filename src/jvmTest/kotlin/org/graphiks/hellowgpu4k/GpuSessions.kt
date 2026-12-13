package org.graphiks.hellowgpu4k

import kotlinx.coroutines.withContext
import org.graphiks.wgpu.toolkit.Wgpu4kWebGpuToolkitExtension
import org.graphiks.wgpu.toolkit.openWgpuSession
import org.graphiks.webgpu.toolkit.Session
import org.graphiks.webgpu.toolkit.SessionConfig
import kotlin.time.Duration.Companion.seconds

/**
 * Opens a wgpu4k session for tests: [openWgpuSession] binds the session to the wgpu
 * instance it opened, so the extension's wgpu-typed handles resolve against it.
 *
 * The block runs admitted as the session's GPU work and dispatched onto the session's
 * execution owner — the same admission withWgpuWindow performs: the extension owns a
 * dedicated pump thread (Progression.EventLoop), and off-owner native GPU calls are
 * not supported.
 */
internal suspend fun <T> withWgpuSession(
    config: SessionConfig = SessionConfig(startupTimeout = 60.seconds),
    block: suspend (Session) -> T,
): T {
    val session = openWgpuSession(Wgpu4kWebGpuToolkitExtension(), config)
    try {
        return session.run {
            withContext(checkNotNull(session.executionOwner) { "the session pins no execution owner" }) {
                block(session)
            }
        }
    } finally {
        // Stop manual progress before shutdown so the shutdown stays admissible.
        session.manualProgress?.stop()
        session.shutdown()
    }
}
