package vagsuite.flash

/**
 * Port of kw1281/BusyWait.cs. Stopwatch.GetTimestamp() -> System.nanoTime() (1 tick == 1 ns, so
 * Stopwatch.Frequency/1000 == 1_000_000 ticks per millisecond).
 */
class BusyWait(msPerCycle: Long) {
    private val _ticksPerCycle: Long = msPerCycle * TicksPerMs
    private var _nextTickTimestamp: Long? = null

    fun DelayUntilNextCycle() {
        if (_nextTickTimestamp == null) {
            _nextTickTimestamp = System.nanoTime() + _ticksPerCycle
        }

        val next = _nextTickTimestamp!!
        // (next - now) > 0 instead of now < next: nanoTime may wrap, only differences are meaningful.
        while (next - System.nanoTime() > 0) {
            Thread.onSpinWait()
        }
        _nextTickTimestamp = next + _ticksPerCycle
    }

    companion object {
        fun Delay(ms: Long) {
            val waiter = BusyWait(ms)
            waiter.DelayUntilNextCycle()
        }

        private const val TicksPerMs: Long = 1_000_000L
    }
}
