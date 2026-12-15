package vagsuite.flash

/**
 * Thrown by [Edc15FlashVM]'s normal `ConnectOnce` (via [Edc15FlashVM.Connect]/
 * `ConnectAuto`, i.e. every ordinary Read/Write Flash call) specifically
 * when the very first, KW1281-mode wakeup pulse DID get a real response from the ECU, but that
 * response reported a protocol version other than 1281 -- for an EDC15, in practice this means
 * only one thing: the ECU is already stuck answering every wakeup in KWP2000 mode directly,
 * i.e. soft-bricked (stuck in the flash loader's boot stub), most likely left that way by an
 * earlier write that didn't complete cleanly.
 *
 * Deliberately a DIFFERENT, more specific exception than the plain
 * [UnableToProceedException] that same wakeup call (`KwpCommon.WakeUp`) throws
 * internally when there's no response at all after its own retries -- that case is an ordinary
 * communication failure (bad connection, wrong baud, ignition off, ...) and should NOT be
 * treated as evidence of a soft-brick. Catching
 * specifically this subtype, not the base [UnableToProceedException], is what lets
 * a caller distinguish "the ECU didn't answer" from "the ECU answered, but wrong" and react
 * only to the latter.
 *
 * Callers that want to auto-recover from this should retry
 * using [Edc15FlashVM.WriteFlashRecovery] instead of the normal write path --
 * that's the one write path that doesn't require a KW1281 wakeup first, specifically built for
 * this exact stuck state.
 *
 * @property ReportedProtocolVersion The protocol version the ECU actually reported on the KW1281-mode
 * wakeup (instead of the expected 1281) -- logged for diagnostic value, not currently used to
 * change behavior, since any non-1281 response from an EDC15 here means the same thing
 * regardless of the exact number.
 */
// PORT: the C# class derives from UnableToProceedException (internal, so a public subclass was not
// possible there either). The Kotlin UnableToProceedException (Exceptions.kt) is final, so this derives
// from Exception directly; nothing relies on the base relationship (the only throw and catch sites are in
// Edc15FlashVM.ConnectOnce/ConnectCore and the exception never escapes ConnectCore). To restore the
// hierarchy make UnableToProceedException `open` and change the base class below.
internal class Edc15SoftBrickDetectedException(val ReportedProtocolVersion: Int) :
    Exception("ECU answered the KW1281 wakeup with protocol version $ReportedProtocolVersion (soft-bricked).")
