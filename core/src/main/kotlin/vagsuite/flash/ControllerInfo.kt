package vagsuite.flash

/** The info returned when a controller wakes up (ports kw1281/ControllerInfo.cs). */
class ControllerInfo(blocks: Iterable<Block>) {
    val Text: String

    /**
     * Just the ASCII identification blocks (e.g. part number/description) -- unlike [Text], this excludes the
     * rendered "Software Coding X, Workshop Code: Y" line, so it can serve as a stable key for measuring-block
     * label-file matching. [Text] is the full identification, used as-is by the console output.
     */
    val AsciiText: String

    val SoftwareCoding: Int

    val WorkshopCode: Int

    init {
        val sb = StringBuilder()
        val asciiSb = StringBuilder()
        var softwareCoding = 0
        var workshopCode = 0
        for (block in blocks) {
            if (block is AsciiDataBlock) {
                sb.append(block.toString())
                asciiSb.append(block.toString())
            } else if (block is CodingWscBlock) {
                sb.append("${System.lineSeparator()}$block${System.lineSeparator()}")
                softwareCoding = block.SoftwareCoding
                workshopCode = block.WorkshopCode
            } else {
                Log.WriteLine("Controller wakeup returned block of type ${block.javaClass.simpleName}")
            }
        }
        Text = sb.toString()
        AsciiText = asciiSb.toString()
        SoftwareCoding = softwareCoding
        WorkshopCode = workshopCode
    }

    override fun toString(): String {
        return Text
    }
}

/** The info returned by the controller to a ReadIdent block (ports kw1281/ControllerIdent.cs). */
class ControllerIdent(blocks: Iterable<Block>) {
    val Text: String

    init {
        val sb = StringBuilder()
        for (block in blocks) {
            if (block is AsciiDataBlock) {
                sb.append(block.toString())
            } else if (block is CodingWscBlock) {
                sb.append(System.lineSeparator())
                sb.append(block.toString())
            } else {
                Log.WriteLine("ReadIdent returned block of type ${block.javaClass.simpleName}")
            }
        }
        Text = sb.toString()
    }

    override fun toString(): String {
        return Text
    }
}
