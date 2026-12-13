package io.github.all2next.vpn.modules.home.ui

import android.os.SystemClock
import android.util.Log
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.all2next.vpn.modules.connection.session.ConnectionLifecycle
import io.github.all2next.vpn.shared.model.VpnState
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConnectButtonFeedbackTest {
    @get:Rule val compose = createComposeRule()

    @Test fun touchDrawsPreparingOnTheFirstFramesWithConnectionStillPending() {
        lateinit var connection: ConnectionLifecycle
        val clicked = AtomicLong()
        val drawn = AtomicLong()
        compose.setContent {
            val scope = rememberCoroutineScope()
            connection = remember(scope) { ConnectionLifecycle(scope) }
            var state by rememberConnectionButtonState(connection.vpnState)
            val renderedState = state
            MaterialTheme {
                ConnectButton(
                    vpnState = renderedState,
                    onClick = {
                        clicked.set(SystemClock.elapsedRealtimeNanos())
                        connection.beginPreparation()
                        state = connection.vpnState.value
                    },
                    modifier = Modifier.drawWithContent {
                        drawContent()
                        if (renderedState == VpnState.PREPARING && clicked.get() > 0) {
                            drawn.compareAndSet(0, SystemClock.elapsedRealtimeNanos())
                        }
                    }
                )
            }
        }

        val samples = List(11) {
            compose.onNodeWithContentDescription("点击连接").performTouchInput { click() }
            compose.onNodeWithContentDescription("准备连接").assertIsDisplayed().assertIsNotEnabled()
            compose.waitUntil(timeoutMillis = 2_000) { drawn.get() > 0 }
            val elapsedMs = (drawn.get() - clicked.get()) / 1_000_000.0
            compose.runOnIdle {
                connection.finishPreparation(connection.revision)
                clicked.set(0)
                drawn.set(0)
            }
            elapsedMs
        }
        val measured = samples.drop(1).sorted()
        Log.i("ConnectButtonFeedback", "Click to preparing draw (ms), warmup=${samples.first()}, measured=$measured")
        assertTrue("Preparing frame exceeded 100ms: $measured", measured.last() <= 100.0)
    }
}
