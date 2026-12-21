package radio.ks3ckc.cwaf.ui.cw

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import radio.ks3ckc.cwaf.cw.CwConfig
import radio.ks3ckc.cwaf.cw.CwEngine
import radio.ks3ckc.cwaf.cw.CwSquelchMode

/**
 * The saved CW settings: their limits, how they are written to and read from
 * the config table, how a waterfall tap becomes a tone, and the labels.
 */
class CwModePrefsTest {

    // ---- defaults ----

    @Test
    fun defaults_areTheModemsOwnDefaults() {
        // A fresh install must run the modem the engine starts with.
        assertThat(CwModePrefs().applyTo(CwConfig())).isEqualTo(CwConfig())
    }

    @Test
    fun applyTo_keepsWhatTheSettingsDoNotCover() {
        val base = CwConfig(sampleRate = 48000, riseTimeMs = 8.0)
        val applied = CwModePrefs(
            charWpm = 25, farnsworthWpm = 15, toneHz = 800,
            squelchMode = CwSquelchMode.SEMI, squelchMarginDb = 6, squelchLevelDb = -55,
        ).applyTo(base)
        assertThat(applied).isEqualTo(
            base.copy(
                charWpm = 25, farnsworthWpm = 15, toneHz = 800.0,
                squelchMode = CwSquelchMode.SEMI, squelchMarginDb = 6.0, squelchLevelDb = -55.0,
            ),
        )
    }

    // ---- limits ----

    @Test
    fun normalized_holdsSpeedInRange() {
        assertThat(CwModePrefs(charWpm = 2, farnsworthWpm = 2).normalized().charWpm).isEqualTo(CwModePrefs.MIN_WPM)
        assertThat(CwModePrefs(charWpm = 200, farnsworthWpm = 200).normalized().charWpm).isEqualTo(CwModePrefs.MAX_WPM)
    }

    @Test
    fun normalized_neverLetsFarnsworthExceedTheKeyingSpeed() {
        // CwConfig rejects farnsworthWpm > charWpm outright, so this must hold
        // before the settings reach the modem.
        val n = CwModePrefs(charWpm = 18, farnsworthWpm = 30).normalized()
        assertThat(n.farnsworthWpm).isEqualTo(18)
        assertThat(n.farnsworthOn).isFalse()
    }

    @Test
    fun normalized_snapsAndClampsTheTone() {
        assertThat(CwModePrefs(toneHz = 654).normalized().toneHz).isEqualTo(650)
        assertThat(CwModePrefs(toneHz = 656).normalized().toneHz).isEqualTo(660)
        assertThat(CwModePrefs(toneHz = 10).normalized().toneHz).isEqualTo(CwModePrefs.MIN_TONE_HZ)
        assertThat(CwModePrefs(toneHz = 9000).normalized().toneHz).isEqualTo(CwModePrefs.MAX_TONE_HZ)
    }

    @Test
    fun everyNormalizedSetting_isAcceptedByTheModem() {
        // CwConfig's init block throws on anything illegal.
        listOf(
            CwModePrefs(charWpm = -5, farnsworthWpm = 99, toneHz = -1),
            CwModePrefs(charWpm = 500, farnsworthWpm = 0, toneHz = 100_000),
        ).forEach { it.applyTo(CwConfig()) }
    }

    // ---- changing the speed ----

    @Test
    fun withSpeed_keepsFarnsworthOff_whenItWasOff() {
        // The Operate stepper has no Farnsworth control: raising the speed must
        // not leave the text speed behind and quietly stretch every gap.
        val faster = CwModePrefs(charWpm = 20, farnsworthWpm = 20).withSpeed(25)
        assertThat(faster.charWpm).isEqualTo(25)
        assertThat(faster.farnsworthWpm).isEqualTo(25)
        assertThat(faster.farnsworthOn).isFalse()
    }

    @Test
    fun withSpeed_keepsTheTextSpeed_whenFarnsworthIsOn() {
        val faster = CwModePrefs(charWpm = 20, farnsworthWpm = 12).withSpeed(25)
        assertThat(faster.charWpm).isEqualTo(25)
        assertThat(faster.farnsworthWpm).isEqualTo(12)
    }

    @Test
    fun withSpeed_capsTheTextSpeed_whenTheKeyingSpeedDropsBelowIt() {
        val slower = CwModePrefs(charWpm = 20, farnsworthWpm = 12).withSpeed(10)
        assertThat(slower.charWpm).isEqualTo(10)
        assertThat(slower.farnsworthWpm).isEqualTo(10)
    }

    @Test
    fun withSpeed_staysInRange() {
        assertThat(CwModePrefs().withSpeed(0).charWpm).isEqualTo(CwModePrefs.MIN_WPM)
        assertThat(CwModePrefs().withSpeed(999).charWpm).isEqualTo(CwModePrefs.MAX_WPM)
    }

    // ---- tap to tune ----

    @Test
    fun waterfallTap_becomesTheToneUnderTheFinger() {
        val span = CwEngine.DISPLAY_MAX_HZ // 0..3000 Hz
        assertThat(toneForWaterfallTap(0.25f, span)).isEqualTo(750)
        assertThat(toneForWaterfallTap(0.5f, span)).isEqualTo(1500)
    }

    @Test
    fun waterfallTap_snapsToTheToneStep() {
        // 0.2181 * 3000 = 654.3 Hz
        assertThat(toneForWaterfallTap(0.2181f, CwEngine.DISPLAY_MAX_HZ)).isEqualTo(650)
    }

    @Test
    fun waterfallTap_atEitherEdge_landsOnAUsableTone() {
        val span = CwEngine.DISPLAY_MAX_HZ
        assertThat(toneForWaterfallTap(0f, span)).isEqualTo(CwModePrefs.MIN_TONE_HZ)
        assertThat(toneForWaterfallTap(1f, span)).isEqualTo(CwModePrefs.MAX_TONE_HZ)
        // A drag that ends outside the view reports a fraction outside 0..1.
        assertThat(toneForWaterfallTap(-0.4f, span)).isEqualTo(CwModePrefs.MIN_TONE_HZ)
        assertThat(toneForWaterfallTap(1.7f, span)).isEqualTo(CwModePrefs.MAX_TONE_HZ)
    }

    @Test
    fun waterfallTap_agreesWithTheTuningCursor() {
        // The cursor is drawn at toneHz / span; a tap on the cursor must give
        // that tone back, or tapping would visibly miss.
        val span = CwEngine.DISPLAY_MAX_HZ
        listOf(300, 650, 1000, 2700).forEach { tone ->
            assertThat(toneForWaterfallTap((tone / span).toFloat(), span)).isEqualTo(tone)
        }
    }

    // ---- saved form ----

    @Test
    fun encodeThenDecode_returnsTheSameSettings() {
        listOf(
            CwModePrefs(),
            CwModePrefs(charWpm = 28, farnsworthWpm = 14, toneHz = 820, squelchMode = CwSquelchMode.OFF),
            CwModePrefs(charWpm = 5, farnsworthWpm = 5, toneHz = 300, squelchMode = CwSquelchMode.AUTO),
            CwModePrefs(squelchMode = CwSquelchMode.SEMI, squelchMarginDb = 4),
            CwModePrefs(squelchMode = CwSquelchMode.MANUAL, squelchLevelDb = -62),
        ).forEach { assertThat(CwModePrefs.decode(it.encode())).isEqualTo(it) }
    }

    @Test
    fun decode_ofNothingSaved_isTheDefaults() {
        assertThat(CwModePrefs.decode(null)).isEqualTo(CwModePrefs())
        assertThat(CwModePrefs.decode("")).isEqualTo(CwModePrefs())
    }

    @Test
    fun decode_ofGarbage_isTheDefaults() {
        assertThat(CwModePrefs.decode("not settings at all")).isEqualTo(CwModePrefs())
        assertThat(CwModePrefs.decode("wpm=fast;tone=high;sq=maybe;;=;x")).isEqualTo(CwModePrefs())
    }

    @Test
    fun decode_keepsTheFieldsItCanRead() {
        val read = CwModePrefs.decode("tone=800;later=whatever")
        assertThat(read).isEqualTo(CwModePrefs(toneHz = 800))
    }

    @Test
    fun theSavedForm_carriesTheSquelchModeAndBothItsValues() {
        val prefs = CwModePrefs(squelchMode = CwSquelchMode.SEMI, squelchMarginDb = 6, squelchLevelDb = -55)
        assertThat(prefs.encode()).isEqualTo("wpm=20;fw=20;tone=650;sq=2;sqm=6;sql=-55")
    }

    @Test
    fun decode_ofTheEarlierOnOffSwitch_keepsWhatTheOperatorChose() {
        // Before the modes, squelch was saved as sq=1 (on) or sq=0 (off), with
        // no margin or level. On becomes automatic; off stays off.
        assertThat(CwModePrefs.decode("wpm=20;fw=20;tone=650;sq=1")).isEqualTo(CwModePrefs())
        assertThat(CwModePrefs.decode("wpm=20;fw=20;tone=650;sq=0"))
            .isEqualTo(CwModePrefs(squelchMode = CwSquelchMode.OFF))
    }

    @Test
    fun decode_ofASquelchModeItDoesNotKnow_isAutomatic() {
        assertThat(CwModePrefs.decode("sq=9").squelchMode).isEqualTo(CwSquelchMode.AUTO)
        assertThat(CwModePrefs.decode("sq=-1").squelchMode).isEqualTo(CwSquelchMode.AUTO)
    }

    @Test
    fun everySquelchMode_hasItsOwnSavedNumber() {
        assertThat(CwModePrefs.SQUELCH_CODES.keys).containsExactlyElementsIn(CwSquelchMode.entries)
        assertThat(CwModePrefs.SQUELCH_CODES.values.toSet()).hasSize(CwSquelchMode.entries.size)
    }

    @Test
    fun squelchValues_areHeldInRange() {
        val wild = CwModePrefs(squelchMarginDb = 500, squelchLevelDb = 12).normalized()
        assertThat(wild.squelchMarginDb).isEqualTo(CwModePrefs.MAX_SQUELCH_MARGIN_DB)
        assertThat(wild.squelchLevelDb).isEqualTo(CwModePrefs.MAX_SQUELCH_LEVEL_DB)

        val low = CwModePrefs.decode("sqm=0;sql=-400")
        assertThat(low.squelchMarginDb).isEqualTo(CwModePrefs.MIN_SQUELCH_MARGIN_DB)
        assertThat(low.squelchLevelDb).isEqualTo(CwModePrefs.MIN_SQUELCH_LEVEL_DB)
    }

    @Test
    fun theDefaultSemiAutomaticMargin_isTheAutomaticOne() {
        // Switching from automatic to semi-automatic must change nothing until
        // the operator moves the margin.
        assertThat(CwModePrefs.DEFAULT_SQUELCH_MARGIN_DB.toDouble()).isEqualTo(CwConfig.AUTO_SQUELCH_MARGIN_DB)
        assertThat(CwModePrefs.DEFAULT_SQUELCH_LEVEL_DB.toDouble()).isEqualTo(CwConfig.DEFAULT_SQUELCH_LEVEL_DB)
    }

    // ---- squelch labels ----

    @Test
    fun thePicker_listsEveryMode_automaticFirst() {
        assertThat(SQUELCH_MODE_ORDER).containsExactlyElementsIn(CwSquelchMode.entries)
        assertThat(SQUELCH_MODE_ORDER.first()).isEqualTo(CwSquelchMode.AUTO)
        assertThat(SQUELCH_MODE_ORDER.map(::squelchModeName))
            .containsExactly("Automatic", "Semi-automatic", "Manual", "Off").inOrder()
    }

    @Test
    fun everyMode_saysWhatItDoes() {
        val descriptions = CwSquelchMode.entries.map(::squelchModeDescription)
        assertThat(descriptions.toSet()).hasSize(CwSquelchMode.entries.size)
        descriptions.forEach { assertThat(it).isNotEmpty() }
    }

    @Test
    fun dbLabels_useARealMinusSign_andRound() {
        assertThat(dbLabel(-42.4)).isEqualTo("−42 dB")
        assertThat(dbLabel(-0.2)).isEqualTo("0 dB")
        assertThat(dbLabel(0.0)).isEqualTo("0 dB")
        assertThat(dbLabel(3.6)).isEqualTo("4 dB")
    }

    @Test
    fun theLiveReadout_givesTheToneTheFloorTheGapAndTheState() {
        assertThat(squelchReadout(levelDb = -24.2, noiseFloorDb = -41.0, open = true))
            .isEqualTo("Tone −24 dB · noise floor −41 dB · 17 dB above · open")
        assertThat(squelchReadout(levelDb = -40.0, noiseFloorDb = -41.0, open = false))
            .isEqualTo("Tone −40 dB · noise floor −41 dB · 1 dB above · closed")
        // A tone momentarily under the floor it is tracked against is 0 above, not negative.
        assertThat(squelchReadout(levelDb = -45.0, noiseFloorDb = -41.0, open = false)).contains(" 0 dB above ")
    }

    @Test
    fun decode_withASpeedButNoTextSpeed_leavesFarnsworthOff() {
        assertThat(CwModePrefs.decode("wpm=30")).isEqualTo(CwModePrefs(charWpm = 30, farnsworthWpm = 30))
    }

    @Test
    fun decode_forcesSavedValuesIntoRange() {
        val read = CwModePrefs.decode("wpm=999;fw=1;tone=99999;sq=0")
        assertThat(read).isEqualTo(
            CwModePrefs(
                charWpm = CwModePrefs.MAX_WPM,
                farnsworthWpm = CwModePrefs.MIN_WPM,
                toneHz = CwModePrefs.MAX_TONE_HZ,
                squelchMode = CwSquelchMode.OFF,
            ),
        )
    }

    // ---- labels ----

    @Test
    fun speedLabel_showsBothSpeeds_onlyWithFarnsworthOn() {
        assertThat(speedLabel(CwModePrefs(charWpm = 20, farnsworthWpm = 20))).isEqualTo("20 WPM")
        assertThat(speedLabel(CwModePrefs(charWpm = 20, farnsworthWpm = 12))).isEqualTo("20/12 WPM")
    }

    @Test
    fun farnsworthLabel_saysOff_whenTheGapsAreNotStretched() {
        assertThat(farnsworthLabel(CwModePrefs(charWpm = 20, farnsworthWpm = 20))).isEqualTo("Off")
        assertThat(farnsworthLabel(CwModePrefs(charWpm = 20, farnsworthWpm = 12))).isEqualTo("12 WPM")
    }

    @Test
    fun cwModeSummary_isSpeedAndTone() {
        assertThat(cwModeSummary(CwModePrefs())).isEqualTo("20 WPM · 650 Hz tone")
        assertThat(cwModeSummary(CwModePrefs(charWpm = 25, farnsworthWpm = 15, toneHz = 800)))
            .isEqualTo("25/15 WPM · 800 Hz tone")
    }

    // ---- config-table store ----

    @Test
    fun configStore_savesUnderItsOwnKey_andReadsItBack() {
        val table = mutableMapOf<String, String>()
        val store = ConfigCwPrefsStore(
            readConfig = { key, onValue -> onValue(table[key]) },
            writeConfig = { key, value -> table[key] = value },
        )
        val prefs = CwModePrefs(charWpm = 22, farnsworthWpm = 22, toneHz = 700, squelchMode = CwSquelchMode.OFF)

        store.save(prefs)

        assertThat(table.keys).containsExactly(CW_MODE_CONFIG_KEY)
        var loaded: CwModePrefs? = null
        store.load { loaded = it }
        assertThat(loaded).isEqualTo(prefs)
    }

    @Test
    fun configStore_withNoRowYet_loadsTheDefaults() {
        val store = ConfigCwPrefsStore(readConfig = { _, onValue -> onValue(null) }, writeConfig = { _, _ -> })
        var loaded: CwModePrefs? = null
        store.load { loaded = it }
        assertThat(loaded).isEqualTo(CwModePrefs())
    }

    @Test
    fun inMemoryStore_returnsWhatWasSaved() {
        val store = InMemoryCwPrefsStore()
        store.save(CwModePrefs(toneHz = 900))
        var loaded: CwModePrefs? = null
        store.load { loaded = it }
        assertThat(loaded).isEqualTo(CwModePrefs(toneHz = 900))
    }
}
