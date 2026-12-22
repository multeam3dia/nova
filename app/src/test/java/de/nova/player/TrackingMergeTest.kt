package de.nova.player

import de.nova.player.tracking.ApplyAction
import de.nova.player.tracking.MediaKey
import de.nova.player.tracking.MergeField
import de.nova.player.tracking.PushChange
import de.nova.player.tracking.TrackingMerge
import de.nova.player.tracking.TrackingService
import de.nova.player.tracking.TrackingState
import de.nova.player.tracking.WatchStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingMergeTest {
    private val s = TrackingService.SIMKL
    private fun state(
        w: Set<MediaKey> = emptySet(),
        r: Map<MediaKey, Int> = emptyMap(),
        st: WatchStatus = WatchStatus.UNKNOWN
    ) = TrackingState(w, r, st)
    private fun merge(base: TrackingState, local: TrackingState, remote: TrackingState) =
        TrackingMerge.merge(base, local, remote, s, "title", "title")

    @Test fun remoteOnlyWatchIsAppliedLocallyWithoutPush() {
        val k = MediaKey(1, 1)
        val r = merge(state(), state(), state(w = setOf(k)))
        assertEquals(listOf(ApplyAction(k, watched = true)), r.apply)
        assertTrue(r.push.isEmpty())
        assertTrue(r.conflicts.isEmpty())
    }

    @Test fun localOnlyWatchIsPushed() {
        val k = MediaKey(1, 1)
        val r = merge(state(), state(w = setOf(k)), state())
        assertEquals(listOf(PushChange(k, watched = true)), r.push)
        assertTrue(r.apply.isEmpty())
    }

    @Test fun localOnlyUnwatchIsPushedWhenRemoteIsStillWatched() {
        val k = MediaKey(1, 1)
        val r = merge(state(w = setOf(k)), state(), state(w = setOf(k)))
        assertTrue(r.conflicts.isEmpty())
        assertEquals(listOf(PushChange(k, watched = false)), r.push)
        assertTrue(r.apply.isEmpty())
        assertFalse(k in r.nextBase.watched)
    }

    @Test fun localUnknownStatusKeepsRemoteStatusAndNeverPushesUnknown() {
        val r = merge(
            state(st = WatchStatus.WATCHING),
            state(st = WatchStatus.UNKNOWN),
            state(st = WatchStatus.WATCHING)
        )
        assertTrue(r.push.isEmpty())
        assertTrue(r.apply.isEmpty())
        assertTrue(r.conflicts.isEmpty())
        assertEquals(WatchStatus.WATCHING, r.nextBase.status)
    }

    @Test fun targetLocalUnknownStatusAdoptsTargetAndCommitsBase() {
        val target = TrackingMerge.mergeTarget(
            state(st = WatchStatus.WATCHING),
            state(st = WatchStatus.UNKNOWN),
            state(st = WatchStatus.WATCHING),
            s,
            "title",
            "title"
        )
        assertTrue(target.push.isEmpty())
        assertTrue(target.conflicts.isEmpty())
        assertTrue(target.canCommitBase)
        assertEquals(WatchStatus.WATCHING, target.nextBase.status)
    }

    @Test fun conflictingStatusKeepsLocalAndOldBase() {
        val r = merge(
            state(st = WatchStatus.WATCHING),
            state(st = WatchStatus.COMPLETED),
            state(st = WatchStatus.ON_HOLD)
        )
        assertEquals(1, r.conflicts.size)
        assertEquals(MergeField.STATUS, r.conflicts.single().field)
        assertEquals(WatchStatus.WATCHING, r.nextBase.status)
        assertTrue(r.apply.isEmpty())
        assertTrue(r.push.isEmpty())
    }

    @Test fun disjointLocalAndRemoteWatchesMergeWithoutConflict() {
        val a = MediaKey(1, 1)
        val b = MediaKey(1, 2)
        val r = merge(state(), state(w = setOf(a)), state(w = setOf(b)))
        assertEquals(listOf(PushChange(a, watched = true)), r.push)
        assertEquals(listOf(ApplyAction(b, watched = true)), r.apply)
        assertTrue(r.conflicts.isEmpty())
        assertTrue(r.nextBase.watched.containsAll(listOf(a, b)))
    }

    @Test fun resumeWithinTwoPointsIsEqualButThreeIsConflict() {
        val k = MediaKey(1, 1)
        val same = merge(
            state(r = mapOf(k to 40)),
            state(r = mapOf(k to 42)),
            state(r = mapOf(k to 41))
        )
        assertTrue(same.conflicts.isEmpty())
        assertTrue(same.push.isEmpty())
        val diff = merge(
            state(r = mapOf(k to 40)),
            state(r = mapOf(k to 50)),
            state(r = mapOf(k to 45))
        )
        assertEquals(MergeField.RESUME, diff.conflicts.single().field)
        assertEquals(40, diff.nextBase.resume[k])
        assertTrue(diff.push.isEmpty())
        assertTrue(diff.apply.isEmpty())
    }

    @Test fun localFinishedIgnoresRemoteResumeWithoutConflictOrApply() {
        val k = MediaKey(1, 1)
        val r = merge(
            state(),
            state(w = setOf(k)),
            state(r = mapOf(k to 40))
        )
        assertEquals(listOf(PushChange(k, watched = true)), r.push)
        assertTrue(r.apply.isEmpty())
        assertTrue(r.conflicts.isEmpty())
        assertTrue(r.nextBase.resume.isEmpty())
        val target = TrackingMerge.mergeTarget(
            state(),
            state(w = setOf(k)),
            state(r = mapOf(k to 40)),
            s,
            "title",
            "title"
        )
        assertEquals(listOf(PushChange(k, watched = true)), target.push)
        assertTrue(target.conflicts.isEmpty())
        assertTrue(target.nextBase.resume.isEmpty())
    }

    @Test fun remoteResumeClearIsAppliedWhenLocalUnchanged() {
        val k = MediaKey(1, 1)
        val r = merge(
            state(r = mapOf(k to 40)),
            state(r = mapOf(k to 40)),
            state()
        )
        assertEquals(listOf(ApplyAction(k, clearResume = true)), r.apply)
    }

    @Test fun completedStatusAloneDoesNotInventWatchedEpisodes() {
        val r = merge(state(), state(), state(st = WatchStatus.COMPLETED))
        assertTrue(r.apply.all { it.watched == null })
        assertEquals(WatchStatus.COMPLETED, r.apply.single().status)
    }

    @Test fun targetChangedKeyGetsConflictWhileSafeLocalDeltaStillPushes() {
        val k = MediaKey(1, 1)
        val changed = MediaKey(1, 2)
        val target = TrackingMerge.mergeTarget(
            state(), state(w = setOf(k)), state(w = setOf(changed)), s, "title", "title"
        )
        assertEquals(listOf(PushChange(k, watched = true)), target.push)
        assertTrue(target.push.none { it.key == changed })
        assertEquals(1, target.conflicts.size)
        assertEquals(changed, target.conflicts.single().key)
        assertFalse(target.canCommitBase)
    }

    @Test fun unchangedTargetGetsLocalDeltaAndEqualTargetCommitsBase() {
        val k = MediaKey(1, 1)
        val push = TrackingMerge.mergeTarget(
            state(), state(w = setOf(k)), state(), s, "title", "title"
        )
        assertEquals(listOf(PushChange(k, watched = true)), push.push)
        assertFalse(push.canCommitBase)
        val equal = TrackingMerge.mergeTarget(
            state(w = setOf(k)), state(w = setOf(k)), state(w = setOf(k)), s, "title", "title"
        )
        assertTrue(equal.push.isEmpty())
        assertTrue(equal.canCommitBase)
    }

    @Test fun remoteRemovalAppliesOnlyWhenLocalDidNotChange() {
        val k = MediaKey(1, 1)
        val removed = merge(state(w = setOf(k)), state(w = setOf(k)), state())
        assertEquals(listOf(ApplyAction(k, watched = false)), removed.apply)
        val localAdded = merge(state(), state(w = setOf(k)), state())
        assertTrue(localAdded.push.any { it.key == k && it.watched == true })
    }
}
