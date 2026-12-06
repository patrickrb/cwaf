package radio.ks3ckc.cwaf.ui.cw

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.k1af.ft8af.GeneralVariables
import org.junit.After
import org.junit.Before
import org.junit.Test
import radio.ks3ckc.cwaf.cw.CwEngine

/**
 * Covers how [CwAppState] loads, edits and uses the operator's callsign, with a
 * fake [CallsignStore] whose answer to a load can be delivered late — the way
 * the real database read lands after the UI is already up.
 *
 * The engine is built with no recorder and no TX backend, so nothing here
 * touches audio or the rig.
 */
class CwAppStateCallsignTest {

    private class FakeStore(var saved: String = "") : CallsignStore {
        val saves = mutableListOf<String>()
        private val pendingLoads = mutableListOf<(String) -> Unit>()

        /** When false, loads wait until [deliverLoads] — a slow database. */
        var answerImmediately = true

        override fun load(onLoaded: (String) -> Unit) {
            if (answerImmediately) onLoaded(saved) else pendingLoads.add(onLoaded)
        }

        override fun save(callsign: String) {
            saves.add(callsign)
            saved = callsign
        }

        fun deliverLoads() {
            val loads = pendingLoads.toList()
            pendingLoads.clear()
            loads.forEach { it(saved) }
        }
    }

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

    private fun stateWith(store: CallsignStore) = CwAppState(CwEngine(null), store)

    // ---- no default ----

    @Test
    fun starts_with_no_callsign() {
        val state = stateWith(FakeStore())

        assertThat(state.myCall).isEmpty()
    }

    @Test
    fun stays_unset_when_nothing_was_ever_saved() {
        val state = stateWith(FakeStore())

        state.loadMyCall()

        assertThat(state.myCall).isEmpty()
        assertThat(canTransmit(state.myCall)).isFalse()
    }

    // ---- loading ----

    @Test
    fun shows_the_saved_callsign_once_loaded() {
        val state = stateWith(FakeStore(saved = "ks3ckc "))

        state.loadMyCall()

        assertThat(state.myCall).isEqualTo("KS3CKC")
    }

    @Test
    fun saved_callsign_appears_when_the_load_finishes_after_the_ui_is_up() {
        val store = FakeStore(saved = "KS3CKC").apply { answerImmediately = false }
        val state = stateWith(store)
        state.loadMyCall()
        assertThat(state.myCall).isEmpty() // first frame: database has not answered yet

        store.deliverLoads()

        assertThat(state.myCall).isEqualTo("KS3CKC")
        assertThat(store.saves).isEmpty() // loading is not an edit
    }

    @Test
    fun a_late_load_does_not_overwrite_what_the_operator_typed_meanwhile() {
        val store = FakeStore(saved = "W1AW").apply { answerImmediately = false }
        val state = stateWith(store)
        state.loadMyCall()

        state.updateMyCall("KS3CKC")
        store.deliverLoads()

        assertThat(state.myCall).isEqualTo("KS3CKC")
    }

    // ---- editing ----

    @Test
    fun typing_normalises_shows_and_saves() {
        val store = FakeStore()
        val state = stateWith(store)

        state.updateMyCall(" ks3ckc/p ")

        assertThat(state.myCall).isEqualTo("KS3CKC/P")
        assertThat(store.saves).containsExactly("KS3CKC/P")
    }

    @Test
    fun input_that_normalises_to_the_same_callsign_is_not_saved_again() {
        val store = FakeStore()
        val state = stateWith(store)
        state.updateMyCall("KS3CKC")

        state.updateMyCall("ks3ckc ")
        state.updateMyCall("KS3CKC!")

        assertThat(store.saves).containsExactly("KS3CKC")
    }

    @Test
    fun clearing_the_field_saves_an_empty_callsign_and_blocks_tx_again() {
        val store = FakeStore(saved = "KS3CKC")
        val state = stateWith(store)
        state.loadMyCall()

        state.updateMyCall("")

        assertThat(state.myCall).isEmpty()
        assertThat(store.saved).isEmpty()
        assertThat(canTransmit(state.myCall)).isFalse()
    }

    @Test
    fun a_saved_callsign_survives_into_a_new_session() {
        val store = FakeStore()
        stateWith(store).updateMyCall("KS3CKC")

        val nextSession = stateWith(store)
        nextSession.loadMyCall()

        assertThat(nextSession.myCall).isEqualTo("KS3CKC")
    }

    @Test
    fun setting_the_cw_callsign_never_sets_the_shared_chassis_callsign() {
        val state = stateWith(FakeStore())

        state.updateMyCall("KS3CKC")

        assertThat(GeneralVariables.myCallsign).isEmpty()
    }

    // ---- macros ----

    @Test
    fun macros_expand_with_the_operators_callsign() {
        val state = stateWith(FakeStore(saved = "KS3CKC"))
        state.loadMyCall()
        state.call = "W1AW"

        assertThat(state.expand("{CALL} DE {MYCALL} K")).isEqualTo("W1AW DE KS3CKC K")
    }

    @Test
    fun no_built_in_macro_names_a_station_when_no_callsign_is_set() {
        val state = stateWith(FakeStore())
        state.call = "W1AW"

        for (macro in state.macros) {
            val expanded = state.expand(macro.text)
            // The only callsign in the result is the one the operator typed for the
            // other station; our own slot is still the unfilled token.
            val callsigns = expanded.split(' ').filter { isValidCallsign(it) }
            assertWithMessage(macro.name).that(callsigns.toSet() - "W1AW").isEmpty()
            if (MYCALL_TOKEN in macro.text) {
                assertWithMessage(macro.name).that(expanded).contains(MYCALL_TOKEN)
            }
        }
    }

    // ---- TX button ----

    @Test
    fun tx_press_is_blocked_and_changes_nothing_without_a_callsign() {
        val state = stateWith(FakeStore())
        state.txPreview = state.expand("CQ CQ CQ DE {MYCALL} K")

        val action = state.pressTx(transmitting = false)

        assertThat(action).isEqualTo(TxButtonAction.BLOCKED)
        assertThat(state.txPreview).isEqualTo("CQ CQ CQ DE {MYCALL} K")
    }

    @Test
    fun tx_press_sends_once_a_callsign_is_set_filling_in_a_macro_staged_before() {
        val state = stateWith(FakeStore())
        state.txPreview = state.expand("CQ CQ CQ DE {MYCALL} K") // staged while unset
        state.updateMyCall("KS3CKC")

        val action = state.pressTx(transmitting = false)

        assertThat(action).isEqualTo(TxButtonAction.SEND)
        assertThat(state.txPreview).isEqualTo("CQ CQ CQ DE KS3CKC K")
    }

    @Test
    fun tx_press_stops_an_over_even_without_a_callsign() {
        val state = stateWith(FakeStore())

        assertThat(state.pressTx(transmitting = true)).isEqualTo(TxButtonAction.STOP)
    }
}
