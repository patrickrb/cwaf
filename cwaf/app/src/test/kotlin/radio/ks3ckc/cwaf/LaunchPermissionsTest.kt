package radio.ks3ckc.cwaf

import android.Manifest
import android.os.Build
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * Covers [launchPermissions] — the list ComposeMainActivity asks for at launch.
 *
 * The app must not prompt for location: the manifest no longer declares it, and
 * nothing reachable in CWAF uses it. Manifest permission strings and
 * Build.VERSION_CODES are compile-time constants, so a bare JUnit runner
 * suffices — no Android runtime needed.
 */
class LaunchPermissionsTest {

    private val minSdk = Build.VERSION_CODES.N
    private val newestSdk = 36

    @Test
    fun neverAsksForLocation_onAnySupportedApiLevel() {
        for (sdk in minSdk..newestSdk) {
            val permissions = launchPermissions(sdk)
            assertWithMessage("API $sdk").that(permissions).containsNoneOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            )
        }
    }

    @Test
    fun alwaysAsksForTheMicrophone() {
        for (sdk in minSdk..newestSdk) {
            assertWithMessage("API $sdk").that(launchPermissions(sdk))
                .contains(Manifest.permission.RECORD_AUDIO)
        }
    }

    @Test
    fun bluetoothConnect_isRequestedFromAndroid12() {
        assertThat(launchPermissions(Build.VERSION_CODES.R))
            .doesNotContain(Manifest.permission.BLUETOOTH_CONNECT)
        assertThat(launchPermissions(Build.VERSION_CODES.S))
            .contains(Manifest.permission.BLUETOOTH_CONNECT)
    }

    @Test
    fun postNotifications_isRequestedFromAndroid13() {
        assertThat(launchPermissions(Build.VERSION_CODES.S_V2))
            .doesNotContain(Manifest.permission.POST_NOTIFICATIONS)
        assertThat(launchPermissions(Build.VERSION_CODES.TIRAMISU))
            .contains(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test
    fun listHasNoDuplicates() {
        val permissions = launchPermissions(newestSdk)
        assertThat(permissions).containsNoDuplicates()
    }
}
