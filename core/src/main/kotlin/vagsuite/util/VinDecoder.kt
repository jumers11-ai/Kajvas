package vagsuite.util

/**
 * Port of VINDecoder.cs: decodes the 17-character VIN of a VAG (VW / Audi / Seat / Skoda) car into make, model,
 * platform, model year, plant and engine type. Pure logic (the C# form frmDecodeVIN only displayed the result).
 *
 * Example VIN: WVWZZZ1KZ4B002803
 */
class VINDecoder {
    fun decodeVINNumber(vinIn: String): VINCarInfo {
        // C# vin.ToUpper(): per-character upper-casing (never changes the length)
        val vin = buildString { for (ch in vinIn) append(Character.toUpperCase(ch)) }
        val retval = VINCarInfo()
        if (vin.length != 17) return retval
        retval.PlantInfo = decodePlantInfo(vin)
        retval.Concern = decodeConcern(vin)
        retval.Makeyear = decodeMakeYear(vin)
        val md = decodeModel(vin, retval.Makeyear)
        retval.Model = md.model
        retval.Platform = md.platform
        retval.Make = md.make
        retval.EngineType = decodeEngineType(vin)
        retval.Valid = true

        return retval
    }

    private fun decodeEngineType(vin: String): String {
        var retval = ""
        when (vin[5]) {
            'A' -> { retval = "Lowest output gas engine" }
            'B' -> { retval = "2nd lowest output gas engine" }
            'D' -> { retval = "VR6" }
            'F' -> { retval = "2nd lowest output diesel engine (1.6/1.9L TD/TDI)" }
            'G' -> { retval = "Lowest output diesel (1.5/1.6L)" }
            else -> {}
        }
        return retval
    }

    private class ModelInfo(val model: String, val platform: String, val make: String)

    private fun decodeModel(vin: String, my: Int): ModelInfo {
        var retval = ""
        var make = ""
        var platform = ""
        val md = vin.substring(6, 8)
        when (md) {
            "12" -> { retval = "Up"; make = "Volkswagen" }
            "70" -> { retval = "Transporter T3"; make = "Volkswagen" }
            "7D" -> { retval = "Transporter T4"; make = "Volkswagen" }
            "7H", "7E", "7F" -> { retval = "Transporter T5"; make = "Volkswagen" }
            "7L" -> { retval = "Touareg"; platform = "PL75"; make = "Volkswagen" }
            "1T" -> { retval = "Touran"; make = "Volkswagen" }
            "5N" -> { retval = "Tiguan"; make = "Volkswagen" }
            "7M", "7N" -> { retval = "Sharan"; make = "Volkswagen" }
            "13" -> { retval = "Scirocco"; make = "Volkswagen" }
            "80", "6N", "9N", "6R", "5R" -> { retval = "Polo"; make = "Volkswagen" }
            "3D" -> { retval = "Phaeton"; make = "Volkswagen"; platform = "D1" }
            "35" -> { retval = "Passat"; make = "Volkswagen" }
            "3C" -> { retval = "Passat"; platform = "B6"; make = "Volkswagen" }
            "3B" -> { retval = "Passat"; platform = "B5"; make = "Volkswagen" }
            "3A" -> { retval = "Passat"; platform = "B4"; make = "Volkswagen" }
            "31" -> { retval = "Passat"; platform = "B3"; make = "Volkswagen" }
            "15" -> { retval = "New Bora"; make = "Volkswagen" }
            "5C", "AT" -> { retval = "New Beetle"; make = "Volkswagen" }
            "1V" -> { retval = "New Beetle"; platform = "A3"; make = "Volkswagen" }
            "1C", "1Y" -> { retval = "New Beetle"; platform = "A4"; make = "Volkswagen" }
            "6E", "6X" -> { retval = "Lupo"; make = "Volkswagen" }
            "5K", "52" -> { retval = "Golf VI"; platform = "A6"; make = "Volkswagen" }
            "16", "AJ" -> { retval = "Jetta VI"; platform = "A6"; make = "Volkswagen" }
            "5M" -> { retval = "Golf V plus"; platform = "A5"; make = "Volkswagen" }
            "1K" -> { retval = "Golf V/Jetta V"; platform = "A5"; make = "Volkswagen" }
            "1J" -> { retval = "Golf IV/Bora/Jetta IV"; make = "Volkswagen"; platform = "A4" }
            "1H" -> { retval = "Golf III/Jetta III/Vento III"; platform = "A3"; make = "Volkswagen" }
            "1G" -> { retval = "Golf II/Jetta II"; make = "Volkswagen" }
            "1E" -> { retval = "Golf cabrio"; make = "Volkswagen" }
            "5Z" -> { retval = "Fox"; make = "Volkswagen" }
            "1F", "AH" -> { platform = "A5"; retval = "Eos"; make = "Volkswagen" }
            "9K", "2K" -> { retval = "Caddy"; make = "Volkswagen" }
            "50" -> { retval = "Corrado"; platform = "A2"; make = "Volkswagen" }
            "8C" -> { retval = "80/90/S2"; make = "Audi"; platform = "B4" }
            "4A" -> { retval = "100/A6/S6"; make = "Audi"; platform = "C4" }
            "44" -> { make = "Audi"; retval = "200/V8"; platform = "D1" }
            "8X" -> { make = "Audi"; retval = "A1" }
            "8Z" -> { make = "Audi"; retval = "A2" }
            "8L" -> { make = "Audi"; retval = "A3/S3"; platform = "A4" }
            "8P", "FM" -> { make = "Audi"; retval = "A3/S3"; platform = "A5" }
            "8D" -> { make = "Audi"; retval = "A4/S4/RS4"; platform = "B5" }
            "8E" -> { make = "Audi"; retval = "A4/S4/RS4"; platform = "B6" }
            "8H" -> { make = "Audi"; retval = "A4/S4/RS4"; platform = "B7" }
            "8K" -> { make = "Audi"; retval = "A4/S4/RS4"; platform = "B8" }
            "8T" -> { make = "Audi"; retval = "A5/S5"; platform = "AU48x" }
            "4F", "FB" -> { make = "Audi"; retval = "A6/S6/RS6"; platform = "C6/AU56x" }
            "4G" -> { make = "Audi"; retval = "A6/A7"; platform = "" }
            "4L", "FD" -> { make = "Audi"; retval = "A7/Q7"; platform = "AU756" }
            "4D" -> { make = "Audi"; retval = "A8/S8"; platform = "D2" }
            "4E", "FA" -> { make = "Audi"; retval = "A8/A8L/S8"; platform = "D3" }
            "4H" -> { make = "Audi"; retval = "A8" }
            "8G" -> { make = "Audi"; retval = "Cabriolet"; platform = "B3" }
            "8B" -> { make = "Audi"; retval = "Coupé"; platform = "B3" }
            "8J" -> { make = "Audi"; retval = "Q3/TT" }
            "8R" -> { make = "Audi"; retval = "Q5" }
            "71" -> { make = "Seat"; retval = "Alhambra" }
            "5P" -> { make = "Seat"; retval = "Altea" }
            "6H" -> { make = "Seat"; retval = "Arosa" }
            "6K", "6L" -> { make = "Seat"; retval = "Ibiza/Cordoba" }
            "3R" -> { make = "Seat"; retval = "Exeo" }
            "6J" -> { make = "Seat"; retval = "Ibiza" }
            "1M", "1P" -> { make = "Seat"; retval = "Leon" }
            "1L" -> { make = "Seat"; retval = "Toledo" }
            "6Y", "5J" -> { make = "Skoda"; retval = "Fabia" }
            "6U" -> { make = "Skoda"; retval = "Felicia" }
            "67" -> { make = "Skoda"; retval = "Pickup" }
            "1U", "1Z" -> { make = "Skoda"; retval = "Octavia" }
            "5L" -> { make = "Skoda"; retval = "Yeti" }
            "3U", "3Y" -> { make = "Skoda"; retval = "Superb" }
            else -> {}
        }
        return ModelInfo(retval, platform, make)
    }

    private fun decodeMakeYear(vin: String): Int {
        var retval = 0
        when (vin[9]) {
            'T' -> { retval = 1996 }
            'V' -> { retval = 1997 }
            'W' -> { retval = 1998 }
            'X' -> { retval = 1999 }
            'Y' -> { retval = 2000 }
            '1' -> { retval = 2001 }
            '2' -> { retval = 2002 }
            '3' -> { retval = 2003 }
            '4' -> { retval = 2004 }
            '5' -> { retval = 2005 }
            '6' -> { retval = 2006 }
            '7' -> { retval = 2007 }
            '8' -> { retval = 2008 }
            '9' -> { retval = 2009 }
            else -> {}
        }
        return retval
    }

    private fun decodeConcern(vin: String): String {
        if (vin.startsWith("WVW")) return "VAG"
        return ""
    }

    private fun decodePlantInfo(vin: String): String {
        var retval = ""
        when (vin[10]) {
            'A' -> { retval = "Ingolstadt" }
            'B' -> { retval = "Bruxelles" }
            'C' -> { retval = "Taipeh, Taiwan" }
            'D' -> { retval = "Bratislava" }
            'E' -> { retval = "Emden" }
            'G' -> { retval = "Steyr, Graz" }
            'H' -> { retval = "Hannover" }
            'K' -> { retval = "Osnabrück" }
            'M' -> { retval = "Puebla, Mexico" }
            'N' -> { retval = "Neckarsulm" }
            'P' -> { retval = "Mosel, Sachsen" }
            'R' -> { retval = "Martorell, Spain" }
            'S' -> { retval = "Salzgitter" }
            'T' -> { retval = "Skoda" }
            'U' -> { retval = "Uitenhage, Zuid Afrika" }
            'V' -> { retval = "Palmela, Portugal" }
            'W' -> { retval = "Wolfsburg" }
            'X' -> { retval = "Poznan" }
            'Y' -> { retval = "Pamplona" }
            'Z' -> { retval = "Zuffenhausem" }
            '0' -> { retval = "Anchieta, Brasil" }
            '2' -> { retval = "Shanghai" }
            '4' -> { retval = "Curitiba, Brasil" }
            '5' -> { retval = "Taubate, Brasil" }
            '8' -> { retval = "Dresden" }
            '9' -> { retval = "Sarajevo" }
            else -> {}
        }
        return retval
    }
}

class VINCarInfo {
    var Concern: String = ""
    var Make: String = ""
    var Model: String = ""
    var PlantInfo: String = ""
    var Makeyear: Int = 0
    var Valid: Boolean = false
    var EngineType: String = ""
    var Platform: String = ""
}
