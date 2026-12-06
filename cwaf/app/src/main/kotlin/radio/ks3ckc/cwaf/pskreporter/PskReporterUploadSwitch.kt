package radio.ks3ckc.cwaf.pskreporter

/**
 * The one switch for PSK Reporter spot upload in this build. CWAF: off.
 *
 * CWAF is a CW app, but it still runs the inherited FT8 decode chain in the
 * background, and that chain hands every decode to [PskReporterSender], which
 * reports it to report.pskreporter.info together with the operator's callsign
 * and grid. CWAF's Play data-safety form and privacy policy say nothing is
 * collected or shared, so that upload has to be impossible here — whatever the
 * `enablePskReporter` config row (default on) or the callsign say.
 *
 * While this is `false` the sender never starts its timer, never queues a spot
 * and never sends a datagram: [PskReporterSender.start], `enqueue` and `flush`
 * each check it first. Turning it on is a product decision that also needs the
 * privacy policy and the Play data-safety form changed.
 */
internal const val PSK_REPORTER_UPLOAD_SUPPORTED = false

/** True when this build may run the PSK Reporter sender at all. */
internal fun pskReporterSenderMayRun(buildSupportsUpload: Boolean): Boolean = buildSupportsUpload

/**
 * True when a decode may be queued for upload: the build supports it
 * ([PSK_REPORTER_UPLOAD_SUPPORTED]), the user setting is on, and a receiver
 * callsign is set. The build switch wins over the other two.
 */
internal fun pskReporterUploadAllowed(
    buildSupportsUpload: Boolean,
    userEnabled: Boolean,
    receiverCallsign: String?,
): Boolean = pskReporterSenderMayRun(buildSupportsUpload) && userEnabled && !receiverCallsign.isNullOrEmpty()
