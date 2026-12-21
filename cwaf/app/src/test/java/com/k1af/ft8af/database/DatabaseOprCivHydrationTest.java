package com.k1af.ft8af.database;

import static com.google.common.truth.Truth.assertThat;

import androidx.test.core.app.ApplicationProvider;

import com.k1af.ft8af.GeneralVariables;
import com.k1af.ft8af.rigs.CivAddressConfig;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The saved CI-V address as the config loader reads it at startup.
 *
 * <p>The key is hex everywhere else, but the settings rig picker used to store
 * it with {@code Int.toString()} — "164" for an IC-705's 0xA4 — which the loader
 * then parsed as hex and truncated to 0x64. From the next launch on, every CI-V
 * frame carried an address no radio answers to, so the rig neither took a band
 * change from the app nor moved the app when its dial was turned. The loader now
 * goes through {@link CivAddressConfig}, which also un-mangles what the old
 * picker wrote.
 *
 * <p>Robolectric for the in-memory database (name = null); nothing on disk.
 */
@RunWith(RobolectricTestRunner.class)
public class DatabaseOprCivHydrationTest {

    private DatabaseOpr opr;
    private int origCivAddress;
    private String origCivAddressStored;
    private boolean origCivAddressFormatKnown;

    @Before
    public void setUp() {
        origCivAddress = GeneralVariables.civAddress;
        origCivAddressStored = GeneralVariables.civAddressStored;
        origCivAddressFormatKnown = GeneralVariables.civAddressFormatKnown;
        GeneralVariables.civAddress = 0x00;
        GeneralVariables.civAddressStored = null;
        GeneralVariables.civAddressFormatKnown = false;
        opr = new DatabaseOpr(ApplicationProvider.getApplicationContext(), null, null, 18);
    }

    @After
    public void tearDown() {
        opr.close();
        GeneralVariables.civAddress = origCivAddress;
        GeneralVariables.civAddressStored = origCivAddressStored;
        GeneralVariables.civAddressFormatKnown = origCivAddressFormatKnown;
    }

    private void store(String... keysAndValues) {
        Map<String, String> config = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            config.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        opr.writeConfigSync(config);
        // The real load path, run synchronously on the test thread.
        new DatabaseOpr.GetAllConfigParameter(opr.getWritableDatabase(), null).doInBackground();
    }

    @Test
    public void hexAddress_loadsAsWritten() {
        store("civ", "a4");

        assertThat(GeneralVariables.civAddress).isEqualTo(0xA4);
        assertThat(GeneralVariables.civAddressStored).isEqualTo("a4");
    }

    @Test
    public void decimalAddressFromTheOldPicker_isRepairedOnLoad() {
        // "164" is 0xA4 written in decimal; read as hex it overflows a byte, so it
        // can only be the old picker's output.
        store("civ", "164");

        assertThat(GeneralVariables.civAddress).isEqualTo(0xA4);
        // The raw text is kept so the connect-time repair can rewrite it as hex.
        assertThat(GeneralVariables.civAddressStored).isEqualTo("164");
        assertThat(GeneralVariables.civAddressFormatKnown).isFalse();
    }

    @Test
    public void formatMarker_marksTheStoredAddressAsTrustedHex() {
        store("civ", "88", CivAddressConfig.FORMAT_KEY, CivAddressConfig.FORMAT_HEX);

        // With the marker, "88" is 0x88 and not an IC-706's 0x58 in decimal.
        assertThat(GeneralVariables.civAddress).isEqualTo(0x88);
        assertThat(GeneralVariables.civAddressFormatKnown).isTrue();
    }

    @Test
    public void whatThePickerNowWrites_survivesARestart() {
        // The settings screen stores encode(address) plus the marker; loading that
        // must give the same address back, for every address a rig can have.
        for (int address : new int[]{0x58, 0x70, 0x94, 0xA4}) {
            GeneralVariables.civAddress = 0x00;
            store("civ", CivAddressConfig.encode(address),
                    CivAddressConfig.FORMAT_KEY, CivAddressConfig.FORMAT_HEX);

            assertThat(GeneralVariables.civAddress).isEqualTo(address);
        }
    }

    @Test
    public void unreadableAddress_fallsBackToTheDefault() {
        store("civ", "zz");

        assertThat(GeneralVariables.civAddress).isEqualTo(CivAddressConfig.DEFAULT_ADDRESS);
    }
}
