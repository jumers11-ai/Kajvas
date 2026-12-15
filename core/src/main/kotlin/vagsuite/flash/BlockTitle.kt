package vagsuite.flash

/**
 * KWP1281 block titles. PORT: C# `enum BlockTitle : byte` -> enum class with the byte in [value]
 * (`(byte)BlockTitle.Login` == `BlockTitle.Login.value`; `(BlockTitle)b` == `BlockTitle.fromValue(b)`, null when the
 * byte is not a known title).
 */
enum class BlockTitle(val value: Int) {
    ReadIdent(0x00),
    ReadRam(0x01),
    GroupReadResponseWithText(0x02),
    ReadRomEeprom(0x03),
    ActuatorTest(0x04),
    FaultCodesDelete(0x05),
    End(0x06), // end output, end of communication
    FaultCodesRead(0x07), // get errors, all errors output
    ACK(0x09),
    NAK(0x0A),
    WriteRomEeprom(0x0C),
    SoftwareCoding(0x10),
    BasicSettingRawDataRead(0x11),
    RawDataRead(0x12),
    ReadEeprom(0x19),
    WriteEeprom(0x1A),
    Custom(0x1B),
    AdaptationRead(0x21),
    AdaptationTest(0x22),
    BasicSettingRead(0x28),
    GroupRead(0x29),
    AdaptationSave(0x2A),
    Login(0x2B),
    SecurityAccessMode2(0x3D),
    SecurityImmoAccess1(0x5C),
    SecurityAccessMode1(0xD7),
    AdaptationResponse(0xE6),
    GroupReadResponse(0xE7),
    ReadEepromResponse(0xEF),
    RawDataReadResponse(0xF4),
    ActuatorTestResponse(0xF5),
    AsciiData(0xF6),
    WriteEepromResponse(0xF9),
    FaultCodesResponse(0xFC),
    ReadRomEepromResponse(0xFD),
    ReadRamResponse(0xFE);

    companion object {
        fun fromValue(value: Int): BlockTitle? {
            val v = value and 0xFF
            for (t in values()) {
                if (t.value == v) return t
            }
            return null
        }
    }
}

// http://nefariousmotorsports.com/forum/index.php?topic=8274.0
// Block Title - Answer
// $00 ECU identification read - $F6
// $01 RAM cells read - $FE
// $02 RAM cells write - $09
// $03 ROM/EPROM/EEPROM read - $FD
// $04 Actuator test - $F5
// $05 Fault codes delete -$FC
// $06 Output end
// $07 Fault codes read - $FC
// $08 ADC channel read - $FB
// $09 Acknowledge
// $0A NoAck
// $0C EPROM/EEPROM write - $F9
// $10 Parameter coding - $F6
// $11 Basic setting read - $F4
// $12 Measuring values read - $F4
// $19 EEPROM (serial) read - $EF
// $1A EEPROM (serial) write - $F9
// $1B Custom usage
// $21 Adaption read - $E6
// $22 Adaption transfer - $E6
// $27 Start download routine - $E8
// $28 Basic setting normed read - $E7
// $29 Measuring values normed read - $E7
// $2A Adaption save - $E6
// $2B Login request - $09/$FD
// $3D Security access mode 2 - $09/$D7
// $D7 Security access mode 1 - $3D

/** VW controller addresses (`(int)ControllerAddress.Ecu` == `ControllerAddress.Ecu.value`). */
enum class ControllerAddress(val value: Int) {
    Ecu(0x01),
    CentralElectric(0x09),
    Airbag(0x15),
    Cluster(0x17),
    CanGateway(0x19),
    Immobilizer(0x25),
    CentralLocking(0x35),
    Navigation(0x37),
    CCM(0x46),
    Radio(0x56),
    RadioManufacturing(0x7C),
}
