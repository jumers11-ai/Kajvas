package vagsuite.logs

import vagsuite.map.TraceChannel
import vagsuite.map.TraceLog

/**
 * Presents a parsed VCDS log as a [TraceLog], so a recorded drive can be traced over a map exactly as the live
 * reading is (C#: the log viewer published its logs and every open map viewer drew them).
 *
 * The wrappers hold the log's own arrays; nothing is copied.
 */
private class LogChannelTrace(private val ch: LogChannel) : TraceChannel {
    override val name: String get() = ch.Name
    override val unit: String get() = ch.Unit
    override val time: DoubleArray get() = ch.Time
    override fun valueAt(t: Double): Double = ch.valueAt(t)
    override fun indexAtOrBefore(t: Double): Int = ch.indexAtOrBefore(t)
}

private class LogFileTrace(private val log: LogFile) : TraceLog {
    override val offset: Double get() = log.Offset
    override val channels: List<TraceChannel> = log.Channels.map { LogChannelTrace(it) }
}

/** This log as a trace source for [vagsuite.map.MapTrace.traceAll]. */
fun LogFile.asTraceLog(): TraceLog = LogFileTrace(this)

/** The channel names of this log, in file order — what a UI offers for picking a map axis by hand. */
fun LogFile.channelNames(): List<String> = Channels.map { it.Name }
