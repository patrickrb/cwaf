package radio.ks3ckc.cwaf.ui.cw

import com.google.common.truth.Truth.assertThat
import com.k1af.ft8af.GeneralVariables
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * Covers [ConfigCallsignStore]: the CW callsign is persisted in the config
 * table under CWAF's own key and never reaches `GeneralVariables.myCallsign`,
 * which the inherited FT8 code treats as "an FT8 station is configured" (PSK
 * Reporter uploads, FT8 TX guard, CQ-reply alerts).
 */
class CwCallsignStoreTest {

    /** Stands in for the config table. */
    private val table = mutableMapOf<String, String>()
    private val reads = mutableListOf<String>()

    private val store = ConfigCallsignStore(
        readConfig = { key, onValue ->
            reads.add(key)
            onValue(table[key])
        },
        writeConfig = { key, value -> table[key] = value },
    )

    private var savedSharedCallsign: String? = null

    @Before
    fun setUp() {
        savedSharedCallsign = GeneralVariables.myCallsign
        GeneralVariables.myCallsign = ""
    }

    @After
    fun tearDown() {
        GeneralVariables.myCallsign = savedSharedCallsign
    }

    @Test
    fun uses_its_own_config_key_not_the_shared_chassis_one() {
        assertThat(CW_CALLSIGN_CONFIG_KEY).isEqualTo("cwCallsign")
        // The chassis matches config names case-insensitively.
        assertThat(CW_CALLSIGN_CONFIG_KEY.equals("callsign", ignoreCase = true)).isFalse()
    }

    @Test
    fun save_writes_only_the_cw_key() {
        store.save("KS3CKC")

        assertThat(table).containsExactly(CW_CALLSIGN_CONFIG_KEY, "KS3CKC")
    }

    @Test
    fun save_leaves_the_shared_chassis_callsign_untouched() {
        store.save("KS3CKC")

        assertThat(GeneralVariables.myCallsign).isEmpty()
    }

    @Test
    fun load_reads_the_cw_key_and_returns_what_was_saved() {
        store.save("KS3CKC")
        var loaded: String? = null

        store.load { loaded = it }

        assertThat(reads).containsExactly(CW_CALLSIGN_CONFIG_KEY)
        assertThat(loaded).isEqualTo("KS3CKC")
    }

    @Test
    fun load_of_a_missing_row_is_empty_not_a_default() {
        var loaded: String? = null

        store.load { loaded = it }

        assertThat(loaded).isEmpty()
    }

    @Test
    fun load_ignores_a_callsign_held_by_the_shared_chassis() {
        GeneralVariables.myCallsign = "W1AW"
        table["callsign"] = "W1AW"
        var loaded: String? = null

        store.load { loaded = it }

        assertThat(loaded).isEmpty()
    }

    @Test
    fun clearing_saves_an_empty_value() {
        store.save("KS3CKC")
        store.save("")
        var loaded: String? = null

        store.load { loaded = it }

        assertThat(loaded).isEmpty()
    }
}
