package radio.ks3ckc.cwaf.ui.cw

import com.k1af.ft8af.database.DatabaseOpr
import com.k1af.ft8af.database.OnAfterQueryConfig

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
 * [readConfig] and [writeConfig] are the database calls, injected so this class
 * can be unit-tested without a database; the app builds it with
 * [configCallsignStore].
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

/**
 * The app's [CallsignStore]: the config table of [databaseOpr]. Both the read
 * and the write are the chassis' async tasks, so neither blocks the main
 * thread; a row that does not exist yet reads back as "".
 */
fun configCallsignStore(databaseOpr: DatabaseOpr): CallsignStore =
    ConfigCallsignStore(configReader(databaseOpr), configWriter(databaseOpr))

/**
 * Read one value from [databaseOpr]'s config table, as the chassis' async task:
 * the answer arrives later, off the main thread. Shared by the CW stores.
 */
internal fun configReader(databaseOpr: DatabaseOpr): (key: String, onValue: (String?) -> Unit) -> Unit =
    { key, onValue ->
        databaseOpr.getConfigByKey(
            key,
            object : OnAfterQueryConfig {
                override fun doOnBeforeQueryConfig(keyName: String?) = Unit

                override fun doOnAfterQueryConfig(keyName: String?, value: String?) = onValue(value)
            },
        )
    }

/** Write one value to [databaseOpr]'s config table, as the chassis' async task. */
internal fun configWriter(databaseOpr: DatabaseOpr): (key: String, value: String) -> Unit =
    { key, value -> databaseOpr.writeConfig(key, value, null) }
