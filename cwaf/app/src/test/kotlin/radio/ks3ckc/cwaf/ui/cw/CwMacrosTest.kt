package radio.ks3ckc.cwaf.ui.cw

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import radio.ks3ckc.cwaf.cw.CwEngine

/**
 * Editable macros: what an edit may be, how the set is saved, and how
 * [CwAppState] holds it. Pure logic — the hold-to-edit gesture and the editor
 * itself are in [CwScreensWiringTest].
 */
class CwMacrosTest {

    private val cq = DEFAULT_CW_MACROS[0]

    // ---- an edit ----

    @Test
    fun anEdit_isTidied_upperCaseOnOneLineSingleSpaced() {
        val edited = editedMacro(cq, "  test ", "cq  test\nde   {MYCALL}\tk ")
        assertThat(edited).isEqualTo(CwMacro("TEST", "F1", "CQ TEST DE {MYCALL} K"))
    }

    @Test
    fun anEdit_keepsTheSlotsKey() {
        assertThat(editedMacro(DEFAULT_CW_MACROS[4], "X", "Y")?.key).isEqualTo("F5")
    }

    @Test
    fun anEdit_withNoNameOrNoText_cannotBeSaved() {
        assertThat(editedMacro(cq, "", "CQ")).isNull()
        assertThat(editedMacro(cq, "   ", "CQ")).isNull()
        assertThat(editedMacro(cq, "CQ", "")).isNull()
        assertThat(editedMacro(cq, "CQ", " \n ")).isNull()
    }

    @Test
    fun anEdit_isCutToTheButtonAndTheOver() {
        val edited = editedMacro(cq, "CONTESTING", "E".repeat(MACRO_TEXT_MAX + 50))!!
        assertThat(edited.name).isEqualTo("CONTES")
        assertThat(edited.text).hasLength(MACRO_TEXT_MAX)
    }

    @Test
    fun theDefaults_areEightMacros_onF1ToF8_andPassTheirOwnRules() {
        assertThat(DEFAULT_CW_MACROS.map { it.key }).containsExactly("F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8").inOrder()
        for (macro in DEFAULT_CW_MACROS) {
            assertThat(editedMacro(macro, macro.name, macro.text)).isEqualTo(macro)
        }
    }

    @Test
    fun theTokenHelp_namesEveryTokenTheKeyerExpands() {
        // expandCwMacro's tokens; one missing here is one an operator never learns of.
        for (token in listOf("{MYCALL}", "{CALL}", "{RST}", "{AR}", "{SK}", "{BT}", "{KN}")) {
            assertThat(MACRO_TOKEN_HELP).contains(token)
            assertThat(expandCwMacro(token, "W1AW", "K1ABC", "599")).isNotEqualTo(token)
        }
    }

    // ---- the saved form ----

    @Test
    fun encodeThenDecode_returnsTheSameMacros() {
        val edited = DEFAULT_CW_MACROS.toMutableList().also {
            it[0] = CwMacro("TEST", "F1", "CQ TEST DE {MYCALL} K")
            it[7] = CwMacro("GL", "F8", "{CALL} GL ES 73 {SK}")
        }
        assertThat(decodeMacros(encodeMacros(edited))).isEqualTo(edited)
        assertThat(decodeMacros(encodeMacros(DEFAULT_CW_MACROS))).isEqualTo(DEFAULT_CW_MACROS)
    }

    @Test
    fun decode_ofNothingSaved_isTheDefaults() {
        assertThat(decodeMacros(null)).isEqualTo(DEFAULT_CW_MACROS)
        assertThat(decodeMacros("")).isEqualTo(DEFAULT_CW_MACROS)
    }

    @Test
    fun decode_keepsTheDefault_forASlotItCannotRead() {
        // Slot 1 is fine, slot 2 has lost its tab, slot 3 its text; the rest are missing.
        val read = decodeMacros("ONE\tFIRST MACRO\nno tab here\nTHREE\t")
        assertThat(read[0]).isEqualTo(CwMacro("ONE", "F1", "FIRST MACRO"))
        assertThat(read.drop(1)).isEqualTo(DEFAULT_CW_MACROS.drop(1))
    }

    @Test
    fun decode_ignoresLinesBeyondTheLastSlot() {
        val tooMany = encodeMacros(DEFAULT_CW_MACROS) + "\nNINE\tNOT A SLOT"
        assertThat(decodeMacros(tooMany)).isEqualTo(DEFAULT_CW_MACROS)
    }

    @Test
    fun encode_cannotBeBrokenByATabOrNewlineInAField() {
        // Neither can be typed into the editor, but the saved form must not depend on that.
        val awkward = DEFAULT_CW_MACROS.toMutableList().also { it[1] = CwMacro("A\tB", "F2", "LINE ONE\nLINE\tTWO") }
        val read = decodeMacros(encodeMacros(awkward))
        assertThat(read[1]).isEqualTo(CwMacro("A B", "F2", "LINE ONE LINE TWO"))
        assertThat(read[2]).isEqualTo(DEFAULT_CW_MACROS[2])
    }

    // ---- stores ----

    @Test
    fun configStore_savesUnderItsOwnKey_andReadsItBack() {
        val table = mutableMapOf<String, String>()
        val store = ConfigCwMacroStore(
            readConfig = { key, onValue -> onValue(table[key]) },
            writeConfig = { key, value -> table[key] = value },
        )
        val macros = DEFAULT_CW_MACROS.toMutableList().also { it[3] = CwMacro("BK", "F4", "BK TU 73") }

        store.save(macros)

        assertThat(table.keys).containsExactly(CW_MACROS_CONFIG_KEY)
        var loaded: List<CwMacro>? = null
        store.load { loaded = it }
        assertThat(loaded).isEqualTo(macros)
    }

    @Test
    fun configStore_withNoRowYet_loadsTheDefaults() {
        val store = ConfigCwMacroStore(readConfig = { _, onValue -> onValue(null) }, writeConfig = { _, _ -> })
        var loaded: List<CwMacro>? = null
        store.load { loaded = it }
        assertThat(loaded).isEqualTo(DEFAULT_CW_MACROS)
    }

    @Test
    fun inMemoryStore_returnsWhatWasSaved() {
        val store = InMemoryCwMacroStore()
        val macros = listOf(CwMacro("ONLY", "F1", "ONE MACRO"))
        store.save(macros)
        var loaded: List<CwMacro>? = null
        store.load { loaded = it }
        assertThat(loaded).isEqualTo(macros)
    }

    // ---- CwAppState ----

    /** A store whose answer to load() is delivered when the test says so. */
    private class FakeMacroStore(private val stored: List<CwMacro> = DEFAULT_CW_MACROS) : CwMacroStore {
        var saved: List<CwMacro>? = null
        var saves = 0
        private var pending: ((List<CwMacro>) -> Unit)? = null
        var answerAtOnce = true

        override fun load(onLoaded: (List<CwMacro>) -> Unit) {
            if (answerAtOnce) onLoaded(stored) else pending = onLoaded
        }

        fun answer() = pending?.invoke(stored)

        override fun save(macros: List<CwMacro>) {
            saved = macros
            saves++
        }
    }

    private object NoCallsign : CallsignStore {
        override fun load(onLoaded: (String) -> Unit) = onLoaded("")

        override fun save(callsign: String) = Unit
    }

    private fun stateWith(store: CwMacroStore) =
        CwAppState(CwEngine(null), NoCallsign, macroStore = store)

    @Test
    fun aFreshState_hasTheDefaultMacros_andNoEditorOpen() {
        val state = stateWith(FakeMacroStore())
        assertThat(state.macros).isEqualTo(DEFAULT_CW_MACROS)
        assertThat(state.editingMacro).isNull()
    }

    @Test
    fun savedMacros_replaceTheDefaults_onLoad_withoutBeingWrittenBack() {
        val saved = DEFAULT_CW_MACROS.toMutableList().also { it[0] = CwMacro("TEST", "F1", "CQ TEST") }
        val store = FakeMacroStore(saved)
        val state = stateWith(store).apply { loadMacros() }

        assertThat(state.macros).isEqualTo(saved)
        assertThat(store.saves).isEqualTo(0)
    }

    @Test
    fun updatingAMacro_changesThatSlotOnly_andSavesTheSet() {
        val store = FakeMacroStore()
        val state = stateWith(store)
        val edited = CwMacro("TEST", "F3", "{CALL} 5NN TU")

        state.updateMacro(2, edited)

        assertThat(state.macros[2]).isEqualTo(edited)
        assertThat(state.macros.filterIndexed { i, _ -> i != 2 }).isEqualTo(DEFAULT_CW_MACROS.filterIndexed { i, _ -> i != 2 })
        assertThat(store.saved).isEqualTo(state.macros)
    }

    @Test
    fun anUpdateThatChangesNothing_orNamesNoSlot_isNotSaved() {
        val store = FakeMacroStore()
        val state = stateWith(store)

        state.updateMacro(0, DEFAULT_CW_MACROS[0])
        state.updateMacro(99, CwMacro("X", "F99", "Y"))
        state.updateMacro(-1, CwMacro("X", "F0", "Y"))

        assertThat(state.macros).isEqualTo(DEFAULT_CW_MACROS)
        assertThat(store.saves).isEqualTo(0)
    }

    @Test
    fun aLateLoad_doesNotUndoAnEditMadeMeanwhile() {
        val stored = DEFAULT_CW_MACROS.toMutableList().also { it[0] = CwMacro("OLD", "F1", "FROM THE DATABASE") }
        val store = FakeMacroStore(stored).apply { answerAtOnce = false }
        val state = stateWith(store).apply { loadMacros() }
        val edited = CwMacro("NEW", "F1", "TYPED JUST NOW")

        state.updateMacro(0, edited)
        store.answer()

        assertThat(state.macros[0]).isEqualTo(edited)
    }

    @Test
    fun anEditedMacro_isWhatTheKeyerExpands() {
        val state = stateWith(FakeMacroStore()).apply { updateMyCall("W1AW") }
        state.updateMacro(0, CwMacro("TEST", "F1", "CQ TEST DE {MYCALL} K"))
        assertThat(state.expand(state.macros[0].text)).isEqualTo("CQ TEST DE W1AW K")
    }
}
