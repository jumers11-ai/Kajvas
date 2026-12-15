package com.vagsuite.edc.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.vagsuite.edc.R

/*
 * Kierunek graficzny: przyrząd pomiarowy, nie aplikacja rozrywkowa.
 *
 * Telefon leży na kierownicy w warsztacie albo w aucie, często w słońcu, czasem po ciemku przy pracującym
 * silniku. Stąd: grafitowe tło bez połysku, panele oddzielone włosowymi liniami zamiast cieni, bursztyn jako
 * jedyny kolor wiodący (barwa podświetlenia zegarów w VAG-ach) i cyjan zarezerwowany wyłącznie dla danych na
 * żywo. Liczby zawsze krojem o stałej szerokości, żeby nie skakały przy zmianie wartości — to w tej aplikacji
 * ważniejsze od ozdobności.
 */

/** Barlow Condensed — wąski, techniczny krój na etykiety i nagłówki; mieści długie polskie słowa. */
val Condensed = FontFamily(
    Font(R.font.barlow_condensed_regular, FontWeight.Normal),
    Font(R.font.barlow_condensed_medium, FontWeight.Medium),
    Font(R.font.barlow_condensed_semibold, FontWeight.SemiBold),
    Font(R.font.barlow_condensed_bold, FontWeight.Bold),
)

/** JetBrains Mono — wszystkie liczby, adresy i wartości pomiarowe. */
val Mono = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
)

// ---------------------------------------------------------------- paleta
/** Tło całej aplikacji: grafit, nie czerń — czerń na OLED-zie zlewa się z ramką telefonu. */
val Graphite = Color(0xFF0B0E11)

/** Panel (karta) na tle grafitu. */
val Panel = Color(0xFF151B21)

/** Panel wyżej w hierarchii: nagłówek karty, wiersz zaznaczony. */
val PanelHigh = Color(0xFF1C242C)

/** Włosowa linia oddzielająca panele i wiersze. */
val Hairline = Color(0xFF28333D)

/** Bursztyn podświetlenia zegarów — kolor wiodący, używany oszczędnie. */
val Amber = Color(0xFFFFB020)
val AmberDim = Color(0xFF6B4A12)

/** Cyjan: wyłącznie dane na żywo i ślad z logu. */
val Live = Color(0xFF35C8F0)

val OkGreen = Color(0xFF4ADE80)
val WarnAmber = Color(0xFFFFB020)
val FailRed = Color(0xFFFF5A52)

/**
 * Obwódka zaznaczenia w siatce mapy. Osobny kolor, bo w edytorze trzeba rozróżnić trzy rzeczy naraz:
 * biały pierścień (komórka na żywo), cyjan [Live] (kursor śladu z logu) i zaznaczenie. Bursztyn odpada,
 * bo zlewa się z żółtymi komórkami mapy ciepła.
 */
val SelectionBlue = Color(0xFF4F9CF7)

/** Tekst drugiego planu: opisy, jednostki, adresy. */
val Muted = Color(0xFF8FA3B4)

private val DarkScheme = darkColorScheme(
    primary = Amber,
    onPrimary = Color(0xFF1A1200),
    primaryContainer = AmberDim,
    onPrimaryContainer = Amber,
    secondary = Live,
    onSecondary = Color(0xFF00242E),
    background = Graphite,
    onBackground = Color(0xFFE8EEF4),
    surface = Panel,
    onSurface = Color(0xFFE8EEF4),
    surfaceVariant = PanelHigh,
    onSurfaceVariant = Muted,
    outline = Hairline,
    outlineVariant = Hairline,
    error = FailRed,
    onError = Color(0xFF2A0000),
)

/*
 * Wariant jasny istnieje dla pracy w pełnym słońcu. Te same akcenty, przyciemnione tak, żeby zachowały kontrast
 * na jasnym tle; „papierowa" biel zamiast czystej, bo czysta biel w słońcu oślepia.
 */
private val LightScheme = lightColorScheme(
    primary = Color(0xFF8A5A00),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFE0A3),
    onPrimaryContainer = Color(0xFF2B1A00),
    secondary = Color(0xFF00627D),
    onSecondary = Color(0xFFFFFFFF),
    background = Color(0xFFF4F1EA),
    onBackground = Color(0xFF14191E),
    surface = Color(0xFFFBF9F4),
    onSurface = Color(0xFF14191E),
    surfaceVariant = Color(0xFFE8E3D9),
    onSurfaceVariant = Color(0xFF55606B),
    outline = Color(0xFFC6BFB2),
    error = Color(0xFFB3261E),
)

/** Czy aktywny jest wariant ciemny — komponenty dobierają po tym kolory spoza schematu. */
@Composable
fun isDark(): Boolean = isSystemInDarkTheme()

private val AppTypography = Typography(
    // nagłówek ekranu
    titleLarge = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.Bold, fontSize = 24.sp, letterSpacing = 0.2.sp),
    // tytuł karty
    titleMedium = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, letterSpacing = 0.4.sp),
    titleSmall = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, letterSpacing = 0.6.sp),
    bodyLarge = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.Normal, fontSize = 16.sp),
    bodyMedium = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.Normal, fontSize = 14.sp),
    // Bez `color`: ten styl jest używany w obu wariantach, a wpisany na sztywno Muted dawał na jasnym tle
    // kontrast poniżej progu czytelności. Kolor dobierają miejsca użycia (zwykle onSurfaceVariant).
    bodySmall = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.Normal, fontSize = 13.sp),
    labelLarge = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, letterSpacing = 0.8.sp),
    labelMedium = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.Medium, fontSize = 12.sp, letterSpacing = 0.6.sp),
    labelSmall = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 0.8.sp),
)

/** Styl każdej liczby w aplikacji: stała szerokość znaku, żeby wartość nie drgała przy zmianie. */
val NumberStyle = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Medium, fontSize = 13.sp)

/** Duży odczyt wartości (podgląd na żywo). */
val ReadoutStyle = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 20.sp)

/** Drobny tekst techniczny: adresy, numery części, zrzut szesnastkowy. */
val TechStyle = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Normal, fontSize = 11.sp, color = Muted)

@Composable
fun VagTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkScheme else LightScheme,
        typography = AppTypography,
        content = content,
    )
}

/**
 * Kolor komórki mapy wg jej wartości: niebieski (nisko) → zielony → żółty → czerwony (wysoko).
 * [t] w zakresie 0..1.
 */
fun heatColor(t: Double): Color {
    val x = t.coerceIn(0.0, 1.0)
    val r: Double
    val g: Double
    val b: Double
    when {
        x < 0.25 -> { val k = x / 0.25; r = 0.10; g = 0.25 + 0.45 * k; b = 0.85 - 0.15 * k }
        x < 0.5 -> { val k = (x - 0.25) / 0.25; r = 0.10 + 0.20 * k; g = 0.70 + 0.10 * k; b = 0.70 - 0.50 * k }
        x < 0.75 -> { val k = (x - 0.5) / 0.25; r = 0.30 + 0.60 * k; g = 0.80 - 0.05 * k; b = 0.20 - 0.10 * k }
        else -> { val k = (x - 0.75) / 0.25; r = 0.90 + 0.05 * k; g = 0.75 - 0.55 * k; b = 0.10 }
    }
    return Color(r.toFloat().coerceIn(0f, 1f), g.toFloat().coerceIn(0f, 1f), b.toFloat().coerceIn(0f, 1f))
}
