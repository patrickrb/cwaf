package radio.ks3ckc.cwaf

import android.Manifest
import android.content.pm.PackageManager
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Guards the manifest against declaring a location permission.
 *
 * Nothing reachable in CWAF uses location yet, and Google Play requires a
 * user-facing feature behind any location permission. Robolectric reads the
 * merged manifest, so this also fails if a dependency's manifest brings one in.
 * Remove this test when the GPS grid / GPS clock settings (and the permission)
 * are restored.
 */
@RunWith(RobolectricTestRunner::class)
class ManifestLocationPermissionTest {

    @Test
    fun manifest_declaresNoLocationPermission() {
        val context = RuntimeEnvironment.getApplication()
        val requested = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions
            .orEmpty()
            .toList()

        // Sanity: the merged manifest was actually read.
        assertThat(requested).contains(Manifest.permission.RECORD_AUDIO)
        assertThat(requested).containsNoneOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        )
    }
}
