package radio.ks3ckc.cwaf.ui.settings

import com.google.common.truth.Truth.assertThat
import com.k1af.ft8af.R
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

/**
 * Guards the app's name in every language the app ships strings for.
 *
 * The translated string files once still carried "FT8AF", the app this one was
 * forked from: a tester whose phone was set to Russian saw "FT8AF" under the
 * launcher icon and "ВЫЙТИ ИЗ FT8AF?" on the exit dialog, while the English
 * strings were correct. The earlier version of this test only looked at
 * English, which is how that shipped.
 *
 * The languages are discovered from the `values-<lang>` resource folders, so a
 * newly added translation is checked without touching this file.
 */
@RunWith(RobolectricTestRunner::class)
class AboutAppNameTest {

    /** "en" (no `values-en` exists, so this is the default strings) plus every translated language. */
    private fun shippedLanguages(): List<String> {
        val resDir = File("src/main/res")
        check(resDir.isDirectory) { "expected to run from the app module directory; no ${resDir.absolutePath}" }
        val language = Regex("^values-([a-z]{2}(-r[A-Z]{2})?)$")
        val translated = resDir.list().orEmpty().mapNotNull { language.find(it)?.groupValues?.get(1) }
        return listOf("en") + translated.sorted()
    }

    /** Run [check] once per shipped language and collect what it returns, keyed by language. */
    private fun <T> perLanguage(check: () -> T): Map<String, T> =
        shippedLanguages().associateWith { language ->
            RuntimeEnvironment.setQualifiers(language)
            check()
        }

    @Test
    fun appName_stringResource_resolves_to_CWAF() {
        assertThat(RuntimeEnvironment.getApplication().getString(R.string.app_name)).isEqualTo("CWAF")
    }

    @Test
    fun translatedLanguages_areDiscovered() {
        // If discovery silently found nothing, the two tests below would pass
        // while checking only English.
        assertThat(shippedLanguages()).containsAtLeast("en", "ru", "fr", "zh-rCN")
    }

    @Test
    fun appName_isCWAF_inEveryShippedLanguage() {
        val wrong = perLanguage { RuntimeEnvironment.getApplication().getString(R.string.app_name) }
            .filterValues { it != "CWAF" }
        assertThat(wrong).isEmpty()
    }

    @Test
    fun noString_carriesTheOldProductName_inAnyShippedLanguage() {
        val leftovers = perLanguage {
            val context = RuntimeEnvironment.getApplication()
            R.string::class.java.fields
                .filter { it.type == Int::class.javaPrimitiveType && it.name !in NOT_THE_APP_NAME }
                .filter { context.getString(it.getInt(null)).contains("FT8AF", ignoreCase = true) }
                .map { it.name }
        }.filterValues { it.isNotEmpty() }
        assertThat(leftovers).isEmpty()
    }

    private companion object {
        /**
         * Strings that contain "FT8AF" without naming this app: the bug-report
         * address is a real mailbox on the ft8af.app domain, shared by the
         * whole AF family.
         */
        val NOT_THE_APP_NAME = setOf("bug_report_email")
    }
}
