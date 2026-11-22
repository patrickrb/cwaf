package radio.ks3ckc.cwaf.ui.settings

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import com.k1af.ft8af.R

/**
 * Guards the app-name label shown on the Settings > About screen, so a future
 * accidental rename or resource-ID swap is caught before it ships.
 */
@RunWith(RobolectricTestRunner::class)
class AboutAppNameTest {

    @Test
    fun appName_stringResource_resolves_to_CWAF() {
        val context = RuntimeEnvironment.getApplication()
        assertThat(context.getString(R.string.app_name)).isEqualTo("CWAF")
    }
}
