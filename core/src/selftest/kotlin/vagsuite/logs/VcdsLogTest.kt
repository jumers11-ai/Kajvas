package vagsuite.logs

private fun check(cond: Boolean, msg: String) { if (!cond) throw IllegalStateException("FAIL: $msg") }
private fun near(a: Double, b: Double) = Math.abs(a - b) <= 1e-9 * Math.max(1.0, Math.abs(b))

/** Classic VCDS layout: two groups (A: rpm + pressure, B: the three IQ values of group 008), comma separated, '.' decimals. */
private val classicLog = listOf(
    "Tuesday,03,January,2023,10:03:56:48373,VCDS Release 19.6.2",
    ",038906019LA,,2.0L R4/4V TDI,,",
    ",Group A:,,,Group B:,,,",
    ",,Engine Speed,Boost Pressure,,IQ (Driver's Request),IQ (Torque Limit by rpm),IQ (Smoke Limit by MAF)",
    "Marker,TIME,2850-3150,900-1200,TIME,0-70,0-70,0-70",
    "Marker,STAMP,/min,,STAMP,mg/H,mg/H,mg/H",
    ",0.00,800,1000,0.00,10.0,50.0,40.0",
    ",0.25,1500,1100,0.25,30.0,50.0,20.0",
    "launch,0.50,2500,1700,0.50,60.0,45.0,70.0",
    ",0.75,3000,1900,0.75,x,45.0,70.0",
    ""
)

private fun checkClassic(log: LogFile, what: String, ecu: String = "038906019LA  2.0L R4/4V TDI") {
    check(log.Header.contains("VCDS Release 19.6.2") && log.Header.contains("2023"), "$what header")
    check(log.Ecu == ecu, "$what ecu '${log.Ecu}'")
    val names = log.Channels.map { it.Name }
    check(names == listOf("Engine Speed", "Boost Pressure", "IQ (Driver's Request)", "IQ (Torque Limit by rpm)", "IQ (Smoke Limit by MAF)", "Injected quantity (min 008)"), "$what channels $names")
    val rpm = log.Channels[0]
    check(rpm.Unit == "/min" && rpm.Spec == "2850-3150" && rpm.Group == "A" && rpm.Visible, "$what rpm meta ${rpm.Unit}/${rpm.Spec}/${rpm.Group}")
    check(rpm.Time.contentEquals(doubleArrayOf(0.0, 0.25, 0.5, 0.75)) && rpm.Value.contentEquals(doubleArrayOf(800.0, 1500.0, 2500.0, 3000.0)), "$what rpm data")
    check(rpm.Min == 800.0 && rpm.Max == 3000.0, "$what rpm min/max")
    val boost = log.Channels[1]
    check(boost.Unit == "mbar", "$what: empty unit of a pressure channel is guessed as mbar, got '${boost.Unit}'")
    val req = log.Channels[2]
    check(req.Group == "B" && req.Unit == "mg/H" && req.Time.size == 3, "$what: the unparsable 'x' sample is skipped (3 samples), got ${req.Time.size}")
    val q = log.Channels[5]
    // min(request, torque limit, MAF limit) at 0, 0.25, 0.5
    check(q.Group == "B" && q.Unit == "mg/H" && q.Value.contentEquals(doubleArrayOf(10.0, 20.0, 45.0)), "$what injected quantity ${q.Value.toList()}")
    check(q.Min == 10.0 && q.Max == 45.0, "$what iq min/max")
    check(log.Markers.size == 1 && log.Markers[0].Text == "launch" && log.Markers[0].Time == 0.5, "$what markers")
    check(log.StartTime == 0.0 && log.EndTime == 0.75, "$what start/end ${log.StartTime} ${log.EndTime}")
    check(rpm.Log === log, "$what back reference")
}

fun main() {
    val parsed = VcdsLogReader.parse(classicLog, path = "C:\\logs\\run1.csv")
    check(parsed.Name == "run1" && parsed.Path == "C:\\logs\\run1.csv", "name from path")
    checkClassic(parsed, "classic")

    // same content from a text with CRLF + BOM-less file bytes (Windows-1252)
    val text = classicLog.joinToString("\r\n") + "\r\n"
    checkClassic(VcdsLogReader.parse(text), "text CRLF")
    checkClassic(VcdsLogReader.read(text.toByteArray(charset("windows-1252")).inputStream(), name = "x"), "stream cp1252")
    checkClassic(VcdsLogReader.parse("\uFEFF" + text), "text with BOM char")

    // semicolon separated, decimal commas (German VCDS)
    val german = listOf(
        "Dienstag;03;Januar;2023;10:03:56:48373;VCDS Release 19.6.2",
        ";038906019LA;;2.0L R4/4V TDI;;",
        ";Group A:;;;Group B:;;;",
        ";;Engine Speed;Boost Pressure;;IQ (Driver's Request);IQ (Torque Limit by rpm);IQ (Smoke Limit by MAF)",
        "Marker;TIME;2850-3150;900-1200;TIME;0-70;0-70;0-70",
        "Marker;STAMP;/min;;STAMP;mg/H;mg/H;mg/H",
        ";0,00;800;1000;0,00;10,0;50,0;40,0",
        ";0,25;1500;1100;0,25;30,0;50,0;20,0",
        "launch;0,50;2500;1700;0,50;60,0;45,0;70,0",
        ";0,75;3000;1900;0,75;x;45,0;70,0"
    )
    val g = VcdsLogReader.parse(german)
    check(g.Channels[0].Time.contentEquals(doubleArrayOf(0.0, 0.25, 0.5, 0.75)), "decimal commas ${g.Channels[0].Time.toList()}")
    // like the C#, the ECU line is only trimmed of ',' and ' ' and has ",," replaced: a ';' line stays as it is
    checkClassic(g, "semicolon", ecu = ";038906019LA;;2.0L R4/4V TDI;;")

    // Advanced mode: one time column per value group, names in the TIME row (no spec row above)
    val adv = listOf(
        "Monday,01,May,2023,VCDS",
        ",1K0 906 023,,",
        ",Group A:,,Group B:,,",
        ",,,,,",
        ",TIME,Engine Speed,TIME,Coolant Temp,",
        ",STAMP,/min,STAMP,\u00B0C,",
        ",0.0,900,0.1,80,",
        ",0.1,950,0.2,81,"
    )
    val a = VcdsLogReader.parse(adv)
    check(a.Channels.map { it.Name } == listOf("Engine Speed", "Coolant Temp"), "advanced names ${a.Channels.map { it.Name }}")
    check(a.Channels[0].Group == "A" && a.Channels[1].Group == "B" && a.Channels[0].Spec == "" && a.Channels[1].Unit == "\u00B0C", "advanced meta")
    check(a.Channels[0].Time.contentEquals(doubleArrayOf(0.0, 0.1)) && a.Channels[1].Time.contentEquals(doubleArrayOf(0.1, 0.2)) &&
        a.Channels[1].Value.contentEquals(doubleArrayOf(80.0, 81.0)), "advanced data")
    check(a.StartTime == 0.0 && near(a.EndTime, 0.2), "advanced start/end")

    // header absent
    try { VcdsLogReader.parse(listOf("a,b", "c,d")); throw IllegalStateException("no exception") }
    catch (e: VcdsLogFormatException) { check(e.message!!.startsWith("Not a VCDS log"), "msg ${e.message}") }
    // header but no numbers
    try {
        VcdsLogReader.parse(listOf("h", "e", "", "", "Marker,TIME,Name", "Marker,STAMP,x", ",abc,def"))
        throw IllegalStateException("no exception")
    } catch (e: VcdsLogFormatException) { check(e.message == "The log has no values.", "msg ${e.message}") }

    // LogChannel helpers
    val ch = LogChannel()
    ch.Time = doubleArrayOf(0.0, 1.0, 2.0, 4.0); ch.Value = doubleArrayOf(0.0, 10.0, 20.0, 60.0)
    check(near(ch.valueAt(0.5), 5.0) && near(ch.valueAt(3.0), 40.0) && ch.valueAt(-0.1).isNaN() && ch.valueAt(4.1).isNaN() && ch.valueAt(4.0) == 60.0, "valueAt")
    check(ch.indexAtOrBefore(-5.0) == 0 && ch.indexAtOrBefore(1.5) == 1 && ch.indexAtOrBefore(2.0) == 2 && ch.indexAtOrBefore(9.0) == 3, "indexAtOrBefore")
    val rs = ch.rangeStats(0.5, 2.5)!!
    check(rs.min == 10.0 && rs.max == 20.0 && near(rs.avg, 15.0), "rangeStats $rs")
    check(ch.rangeStats(2.1, 3.9) == null, "rangeStats none")
    println("VcdsLogTest OK")
}
