package radio.ks3ckc.cwaf.ui.cw

/**
 * Config-table key for the CW operator's callsign.
 *
 * Deliberately CWAF's own key, not the shared chassis' `callsign` key behind
 * `GeneralVariables.myCallsign`. The inherited FT8 code still running in this
 * app treats a non-empty `GeneralVariables.myCallsign` as "an FT8 station is
 * configured": it is the receiver callsign for PSK Reporter uploads, one of the
 * two guards on the FT8 transmitter, what CQ-reply alerts match against, and
 * what the LAN log page shows. Keeping the CW callsign out of that variable
 * means setting it cannot switch any of that on. Wire the two together only as
 * a deliberate decision, feature by feature.
 */
internal const val CW_CALLSIGN_CONFIG_KEY = "cwCallsign"

/** Where the operator's own callsign is kept between sessions. */
interface CallsignStore {
    /**
     * Read the saved callsign and pass it to [onLoaded] ("" when none is saved).
     * The read may be asynchronous: [onLoaded] can run later and on any thread.
     */
    fun load(onLoaded: (String) -> Unit)

    fun save(callsign: String)
}

/**
 * [CallsignStore] backed by the app's local config table, under
 * [CW_CALLSIGN_CONFIG_KEY]. Nothing else is read or written — in particular not
 * `GeneralVariables.myCallsign` (see [CW_CALLSIGN_CONFIG_KEY]).
 *
 * [readConfig] and [writeConfig] are the database calls; the app passes
 * `databaseOpr.getConfigByKey` / `databaseOpr.writeConfig`, both of which run
 * off the main thread. They are injected so this class can be unit-tested
 * without a database.
 */
class ConfigCallsignStore(
    private val readConfig: (key: String, onValue: (String?) -> Unit) -> Unit,
    private val writeConfig: (key: String, value: String) -> Unit,
) : CallsignStore {

    override fun load(onLoaded: (String) -> Unit) {
        readConfig(CW_CALLSIGN_CONFIG_KEY) { value -> onLoaded(value.orEmpty()) }
    }

    override fun save(callsign: String) {
        writeConfig(CW_CALLSIGN_CONFIG_KEY, callsign)
    }
}
