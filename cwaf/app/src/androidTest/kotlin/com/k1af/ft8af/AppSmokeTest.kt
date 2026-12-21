package com.k1af.ft8af

import android.Manifest
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import radio.ks3ckc.cwaf.ComposeMainActivity

/**
 * Instrumented smoke test. Launches the real ComposeMainActivity on a device
 * (or emulator) and asserts it reaches RESUMED without throwing.
 *
 * Runs in CI on an emulator via the `instrumented` job in
 * .github/workflows/build-release.yml. Local invocation:
 *   cd ft8af && cmd.exe /c "gradlew.bat connectedDebugAndroidTest"
 */
@RunWith(AndroidJUnit4::class)
class AppSmokeTest {

    /**
     * ComposeMainActivity.onCreate requests this dangerous permission. On a
     * fresh install the system permission dialog sits on top of the activity,
     * which then never leaves PAUSED and the RESUMED assertion below times out.
     * Pre-granting it lets the activity reach RESUMED so the test exercises
     * the real launch path rather than the one-time permission prompt. (On the
     * API-30 CI image BLUETOOTH_CONNECT/POST_NOTIFICATIONS aren't requested, so
     * RECORD_AUDIO is the only dialog-triggering permission.)
     *
     * Only grant permissions the manifest declares: GrantPermissionRule fails
     * the run for one the app does not request. Location is no longer declared
     * (see the note in AndroidManifest.xml), so it must not be listed here.
     */
    @get:Rule
    val permissionRule: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.RECORD_AUDIO,
    )

    @Test
    fun composeMainActivity_launchesAndReachesResumed() {
        ActivityScenario.launch(ComposeMainActivity::class.java).use { scenario ->
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.onActivity { activity ->
                assertThat(activity).isNotNull()
                assertThat(activity.isFinishing).isFalse()
            }
        }
    }
}
