package radio.ks3ckc.cwaf.cw

import kotlin.math.ceil

/**
 * Turns a dB spectrum into the 0..1 brightness the waterfall draws, by putting
 * the band's own noise at the dark end.
 *
 * Brightness runs from [floorOffsetDb] above the noise floor (0) to [rangeDb]
 * above that (1), so it depends only on how far a bin stands above the noise.
 * The picture is the same whether the rig's audio is quiet or hot: noise is a
 * faint speckle and a signal is a bright trace.
 *
 * ## Finding the noise floor
 * The bins of one frame fall into up to three groups: noise inside the rig's
 * passband, a few signals standing above it, and — when the rig's filter is
 * narrower than the display — bins outside the passband, far below it. The
 * noise is the highest level at which bins are *crowded*: signals are few and
 * spread over many levels, while noise bins bunch within a few dB of each
 * other. So the floor is taken from the highest crowd: going down from the
 * loudest level, the first [CLUSTER_DB]-wide band of levels to hold at least
 * [clusterShare] of the bins, followed on down to where that crowd is densest
 * (which is the same place whether or not signals stand above it). A plain
 * quantile of
 * all the bins would do for a wide passband, but lands outside the passband as
 * soon as the filter is narrow, and then the whole passband draws as solid
 * colour.
 *
 * One frame can still get it wrong, and wrong by a lot: a dozen equally strong
 * stations keyed at the same instant look like a crowd, and a passband only
 * just wide enough can miss the count. So the floor in force is the median of
 * the last [historyFrames] frames' answers — the odd frame is outvoted instead
 * of averaged in, and a lasting change still takes over within a second or so.
 *
 * @param rangeDb       dB from the darkest drawn level to full brightness
 * @param floorOffsetDb where the dark end sits above the noise floor. Noise in
 *                      a bin swings several dB either side of its average; this
 *                      leaves only its peaks showing, about one bin in fifteen
 * @param clusterShare  the fraction of a frame's bins that must sit within
 *                      [CLUSTER_DB] of each other to count as the noise. A
 *                      tenth of a 3 kHz display: a rig filter down to about
 *                      400 Hz still shows up as the crowd
 * @param historyFrames how many frames' floors the one in force is the median of
 */
class WaterfallScaler(
    private val rangeDb: Float = 36f,
    private val floorOffsetDb: Float = 5f,
    private val clusterShare: Float = 0.10f,
    private val historyFrames: Int = 15,
) {
    init {
        require(rangeDb > 0f) { "rangeDb must be > 0" }
        require(clusterShare > 0f && clusterShare <= 1f) { "clusterShare must be in (0, 1]" }
        require(historyFrames >= 1) { "historyFrames must be >= 1" }
    }

    private val history = ArrayDeque<Float>()

    /** The noise floor being tracked, in dB; NaN until a frame has been tracked. */
    var floorDb: Float = Float.NaN
        private set

    /**
     * Brightness for one frame of [powerDb] (see [SimpleFft.powerDb]).
     *
     * @param track whether this frame is off the air and should move the tracked
     *              floor. Pass false for audio that is not, such as the loopback
     *              self-test's clean synthetic tone, which has no noise to find.
     *              Such a frame is drawn against the floor already tracked, or,
     *              when there is none yet, shows its own top [rangeDb]
     */
    fun scale(powerDb: FloatArray, track: Boolean = true): FloatArray {
        if (powerDb.isEmpty()) return powerDb
        val floor = when {
            track -> {
                history.addLast(noiseFloorOf(powerDb))
                while (history.size > historyFrames) history.removeFirst()
                history.sorted()[history.size / 2].also { floorDb = it }
            }
            !floorDb.isNaN() -> floorDb
            else -> powerDb.max() - rangeDb - floorOffsetDb
        }
        val dark = floor + floorOffsetDb
        return FloatArray(powerDb.size) { ((powerDb[it] - dark) / rangeDb).coerceIn(0f, 1f) }
    }

    /**
     * The noise floor of one frame: the median of the bins in the densest
     * [CLUSTER_DB]-wide band of levels of the highest crowd (see the class
     * comment). For plain noise that is just under its average level. When the
     * bins are spread so evenly that no band is crowded, the median of them all.
     */
    internal fun noiseFloorOf(powerDb: FloatArray): Float {
        val lowest = powerDb.min()
        val buckets = ((powerDb.max() - lowest) / BUCKET_DB).toInt() + 1
        val counts = IntArray(buckets)
        for (db in powerDb) counts[((db - lowest) / BUCKET_DB).toInt().coerceIn(0, buckets - 1)]++

        // inWindow[top]: how many bins fall in the CLUSTER_BUCKETS buckets ending at `top`.
        val inWindow = IntArray(buckets) { top ->
            var sum = 0
            for (b in (top - CLUSTER_BUCKETS + 1).coerceAtLeast(0)..top) sum += counts[b]
            sum
        }
        val needed = ceil(powerDb.size * clusterShare).toInt().coerceAtLeast(1)
        // Down from the loudest level to the first window crowded enough...
        var top = buckets - 1
        while (top >= 0 && inWindow[top] < needed) top--
        if (top < 0) return powerDb.sorted()[powerDb.size / 2]
        // ...then on down for as long as the crowd keeps getting denser.
        while (top > 0 && inWindow[top - 1] >= inWindow[top]) top--

        val windowLow = lowest + (top - CLUSTER_BUCKETS + 1) * BUCKET_DB
        val windowHigh = lowest + (top + 1) * BUCKET_DB
        val inCluster = powerDb.filter { it >= windowLow && it <= windowHigh }.sorted()
        return if (inCluster.isEmpty()) lowest else inCluster[inCluster.size / 2]
    }

    companion object {
        /** Histogram resolution used to find the noise. */
        private const val BUCKET_DB = 1f

        /** The noise cluster's window, in buckets. */
        private const val CLUSTER_BUCKETS = 9

        /**
         * How wide a band of levels the noise is looked for in. Three quarters
         * of the bins of plain noise fall within a band this wide.
         */
        const val CLUSTER_DB = BUCKET_DB * CLUSTER_BUCKETS
    }
}
