package vagsuite.flash

/**
 * C# `UnableToProceedException` (kw1281/UnableToProceedException.cs): thrown after the user-facing
 * explanation has already been logged; callers just stop.
 */
class UnableToProceedException(message: String? = null) : Exception(message)

/** C# `UnexpectedProtocolException` (kw1281/UnexpectedProtocolException.cs). */
class UnexpectedProtocolException : Exception {
    constructor() : super()
    constructor(message: String?) : super(message)
    constructor(message: String?, innerException: Throwable?) : super(message, innerException)
}

/**
 * PORT: C# `System.OperationCanceledException`, which the EDC15/EDC16 flash code throws when the user's
 * `isStopRequested` lambda fires. Deliberately a plain RuntimeException (NOT java.util.concurrent.
 * CancellationException, which is an IllegalStateException and would be swallowed by code that catches the
 * port of C# InvalidOperationException).
 */
class OperationCanceledException(message: String? = null) : RuntimeException(message)
