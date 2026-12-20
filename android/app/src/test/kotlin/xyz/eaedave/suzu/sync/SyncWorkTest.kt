package xyz.eaedave.suzu.sync

import java.time.Instant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Using the widget pulls at most once per 10 s: a burst of taps is one sync,
// and a phone that never synced (or kept a broken stamp) always pulls.
class SyncWorkTest {
  private val now = Instant.parse("2026-12-20T12:00:00.000Z").toEpochMilli()

  @Test
  fun pullsOnlyWhenTheLastSyncIsOld() {
    assertTrue(SyncWork.stale("", now))
    assertTrue(SyncWork.stale("not a stamp", now))
    assertFalse(SyncWork.stale("2026-12-20T11:59:55.000Z", now))
    assertTrue(SyncWork.stale("2026-12-20T11:59:50.000Z", now))
    assertTrue(SyncWork.stale("2026-12-20T11:52:00.000Z", now))
  }
}
