package radio.ks3ckc.cwaf.ui.cw

import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.k1af.ft8af.GeneralVariables
import com.k1af.ft8af.database.DatabaseOpr
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Round-trips the callsign through the real config table with the store the app
 * uses ([configCallsignStore]): what one "session" saves, a fresh store reads
 * back. Robolectric, because [DatabaseOpr] is a SQLiteOpenHelper; the database
 * is in-memory (name = null), so nothing on disk is touched.
 */
@RunWith(RobolectricTestRunner::class)
class CwCallsignConfigTableTest {

    private lateinit var opr: DatabaseOpr
    private var savedSharedCallsign: String? = null

    @Before
    fun setUp() {
        savedSharedCallsign = GeneralVariables.myCallsign
        GeneralVariables.myCallsign = ""
        opr = DatabaseOpr(ApplicationProvider.getApplicationContext(), null, null, 18)
    }

    @After
    fun tearDown() {
        opr.close()
        GeneralVariables.myCallsign = savedSharedCallsign
    }

    /** The read is an async task that answers on a worker thread; wait for it. */
    private fun loadBlocking(store: CallsignStore): String {
        val answered = CountDownLatch(1)
        var loaded: String? = null
        store.load {
            loaded = it
            answered.countDown()
        }
        assertThat(answered.await(10, TimeUnit.SECONDS)).isTrue()
        return loaded!!
    }

    @Test
    fun fresh_database_has_no_callsign() {
        assertThat(loadBlocking(configCallsignStore(opr))).isEmpty()
    }

    @Test
    fun saved_callsign_is_read_back_by_a_new_store_on_the_same_database() {
        configCallsignStore(opr).save("KS3CKC")

        // The chassis runs its database tasks one at a time, in order, so this
        // read is queued behind the write above.
        assertThat(loadBlocking(configCallsignStore(opr))).isEqualTo("KS3CKC")
    }

    @Test
    fun the_row_is_written_under_the_cw_key_and_the_shared_key_stays_absent() {
        val store = configCallsignStore(opr)
        store.save("KS3CKC")
        loadBlocking(store) // wait until the write has run

        val config = opr.allConfigSync
        assertThat(config).containsEntry(CW_CALLSIGN_CONFIG_KEY, "KS3CKC")
        assertThat(config).doesNotContainKey("callsign")
        assertThat(GeneralVariables.myCallsign).isEmpty()
    }

    @Test
    fun saving_again_replaces_the_row() {
        val store = configCallsignStore(opr)
        store.save("KS3CKC")
        store.save("W1AW")

        assertThat(loadBlocking(store)).isEqualTo("W1AW")
    }
}
