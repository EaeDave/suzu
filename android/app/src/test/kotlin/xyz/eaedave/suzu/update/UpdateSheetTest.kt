package xyz.eaedave.suzu.update

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** What the sheet says and offers at each step of an update. */
@RunWith(RobolectricTestRunner::class)
class UpdateSheetTest {
  @get:Rule val compose = createEmptyComposeRule()

  private var step by mutableStateOf<Step>(Step.Offered)

  private fun progress(fraction: Float) = compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(fraction, 0f..1f)))

  @Test
  fun stepsOfAnUpdate() {
    Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
      UpdateSheet(Release("0.2.0", listOf("Novidade"), "https://example.com/suzu.apk"), "0.1.9", step, {}, {}, {}, {}, {}, {})
    }
    compose.onNodeWithText("Update now").assertExists()

    // GitHub has not said the size yet: no made-up progress.
    step = Step.Downloading()
    compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
    compose.onNodeWithText("Downloading…").assertExists()

    step = Step.Downloading(14_000_000, 28_000_000)
    progress(0.5f).assertExists()
    compose.onNodeWithText("14 of 28 MB").assertExists()
    compose.onNodeWithText("Cancel").assertExists()
    compose.onNodeWithText("Novidade").assertExists()

    // Installing is Android's: nothing left to cancel.
    step = Step.Installing
    progress(1f).assertExists()
    compose.onNodeWithText("Installing…").assertExists()
    compose.onNodeWithText("Cancel").assertDoesNotExist()

    step = Step.Confirming(Intent())
    compose.onNodeWithText("Install").assertExists()
    progress(1f).assertDoesNotExist()
  }
}
