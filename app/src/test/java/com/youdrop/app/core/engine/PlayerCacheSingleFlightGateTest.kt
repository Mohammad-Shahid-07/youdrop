package com.youdrop.app.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PlayerCacheSingleFlightGateTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun solverDir(cacheDir: File): File = File(cacheDir, "challenge-solver").apply { mkdirs() }

    private fun writePlayerFile(cacheDir: File, name: String, bytes: Int): File =
        File(solverDir(cacheDir), name).apply { writeBytes(ByteArray(bytes) { 1 }) }

    @Test
    fun warmCacheBypassesGateWithoutAcquiringLease() {
        val cacheDir = tempFolder.newFolder("warm")
        writePlayerFile(cacheDir, "player,3Ae03ac44d-tcl.json", 2048)
        val gate = PlayerCacheSingleFlightGate.GateState()

        assertTrue(gate.isWarm(cacheDir))
        assertEquals(
            PlayerCacheSingleFlightGate.AcquireStatus.WARM,
            gate.tryAcquire(cacheDir, "task-1", isYouTube = true).status
        )
        assertEquals(
            PlayerCacheSingleFlightGate.AcquireStatus.WARM,
            gate.tryAcquire(cacheDir, "task-2", isYouTube = true).status
        )
        assertNull(gate.currentLeader())
    }

    @Test
    fun nonYouTubeTaskSkipsGateEvenWhenCold() {
        val cacheDir = tempFolder.newFolder("non-yt")
        val gate = PlayerCacheSingleFlightGate.GateState()

        assertEquals(
            PlayerCacheSingleFlightGate.AcquireStatus.SKIPPED_NOT_YOUTUBE,
            gate.tryAcquire(cacheDir, "task-1", isYouTube = false).status
        )
        assertNull(gate.currentLeader())
    }

    @Test
    fun coldCacheAllowsSingleLeaderAndDefersOtherYouTubeTasks() {
        val cacheDir = tempFolder.newFolder("cold")
        val gate = PlayerCacheSingleFlightGate.GateState()

        val first = gate.tryAcquire(cacheDir, "task-1", isYouTube = true)
        val second = gate.tryAcquire(cacheDir, "task-2", isYouTube = true)
        val leaderAgain = gate.tryAcquire(cacheDir, "task-1", isYouTube = true)

        assertEquals(PlayerCacheSingleFlightGate.AcquireStatus.LEADER, first.status)
        assertEquals(PlayerCacheSingleFlightGate.AcquireStatus.WAIT, second.status)
        assertEquals("task-1", second.leaderTaskId)
        assertEquals(PlayerCacheSingleFlightGate.AcquireStatus.LEADER, leaderAgain.status)
    }

    @Test
    fun pluginMarkerAndTinyFileDoNotCountAsWarm() {
        val cacheDir = tempFolder.newFolder("marker-only")
        File(cacheDir, "player_cache_plugin.txt").writeText("enabled")
        writePlayerFile(cacheDir, "player,3Apartial.json", 128)
        val gate = PlayerCacheSingleFlightGate.GateState()

        assertFalse(gate.isWarm(cacheDir))
        assertEquals(
            PlayerCacheSingleFlightGate.AcquireStatus.LEADER,
            gate.tryAcquire(cacheDir, "task-1", isYouTube = true).status
        )
    }

    @Test
    fun gateReleasesOnlyOnceNewPlayerFileIsStableAcrossTwoPolls() {
        val cacheDir = tempFolder.newFolder("stable")
        val gate = PlayerCacheSingleFlightGate.GateState()
        assertEquals(
            PlayerCacheSingleFlightGate.AcquireStatus.LEADER,
            gate.tryAcquire(cacheDir, "task-1", isYouTube = true).status
        )

        val file = writePlayerFile(cacheDir, "player,3Ae03ac44d-tcl.json", 4096)
        val poll1 = gate.releaseIfCacheStable(cacheDir, "task-1", emptyMap())
        assertFalse(poll1.released)
        assertEquals("task-1", gate.currentLeader())

        // Growing file is not stable yet.
        file.writeBytes(ByteArray(8192) { 2 })
        val poll2 = gate.releaseIfCacheStable(cacheDir, "task-1", poll1.snapshot)
        assertFalse(poll2.released)

        // Same size across consecutive polls releases immediately for waiting tasks.
        val poll3 = gate.releaseIfCacheStable(cacheDir, "task-1", poll2.snapshot)
        assertTrue(poll3.released)
        assertEquals("player,3Ae03ac44d-tcl.json", poll3.fileName)
        assertEquals(8192L, poll3.fileBytes)
        assertNull(gate.currentLeader())
    }

    @Test
    fun staleOwnerCannotReleaseNewerLeader() {
        val cacheDir = tempFolder.newFolder("owner")
        val gate = PlayerCacheSingleFlightGate.GateState()
        gate.tryAcquire(cacheDir, "task-1", isYouTube = true)
        assertFalse(gate.release("task-2"))
        assertEquals("task-1", gate.currentLeader())
        assertTrue(gate.release("task-1"))
        assertNull(gate.currentLeader())
    }

    @Test
    fun boundedTimeoutLetsWaitersProceedWithoutDeadlock() {
        var now = 1_000L
        val cacheDir = tempFolder.newFolder("timeout")
        val gate = PlayerCacheSingleFlightGate.GateState(timeoutMs = 90_000L, nowMs = { now })

        assertEquals(
            PlayerCacheSingleFlightGate.AcquireStatus.LEADER,
            gate.tryAcquire(cacheDir, "task-1", isYouTube = true).status
        )
        now += 45_000L
        assertEquals(
            PlayerCacheSingleFlightGate.AcquireStatus.WAIT,
            gate.tryAcquire(cacheDir, "task-2", isYouTube = true).status
        )
        now += 45_000L
        val afterTimeout = gate.tryAcquire(cacheDir, "task-2", isYouTube = true)
        assertEquals(PlayerCacheSingleFlightGate.AcquireStatus.TIMEOUT_PROCEED, afterTimeout.status)
        assertNull(gate.currentLeader())
    }
}
