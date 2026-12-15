package vagsuite.model

/** Gearbox type of a code block (C#: GearboxType). */
enum class GearboxType { Automatic, Manual, FourWheelDrive }

/** C#: EDCFileType. Only EDC15P is supported by the Android port; the rest are kept for parity. */
enum class EDCFileType { EDC15P, EDC15P6, EDC15V, EDC15M, EDC15C, EDC16, EDC17, MSA6, MSA11, MSA12, MSA15, Unknown }

enum class ChecksumResult { ChecksumOK, ChecksumFail, ChecksumTypeError, ChecksumTypeUnknown }

enum class ChecksumType {
    VAG_EDC15P_V41, VAG_EDC15P_V41V2, VAG_EDC15P_V41_2002,
    VAG_EDC15VM_V41, VAG_EDC15VM_V41V2, VAG_EDC15VM_V41_2002,
    Unknown
}

/** C#: MapViewerEx.AxisIdent (used by the parser to say which axis of a symbol is meant). */
enum class AxisIdent { X_Axis, Y_Axis, Z_Axis }

/** C#: GenericComparer.SortOrder. */
object GenericComparer {
    enum class SortOrder { Ascending, Descending }
}
