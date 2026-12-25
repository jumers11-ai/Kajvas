package com.vagsuite.edc.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vagsuite.edc.R

/*
 * Kierunek graficzny: nocny kokpit.
 *
 * Telefon leży na kierownicy w warsztacie albo w aucie, często w słońcu, czasem po ciemku przy pracującym
 * silniku. Stąd: głębokie, chłodne tło, duże gładkie płyty bez ramek i pasków, bursztyn jako jedyny kolor
 * wiodący (barwa podświetlenia zegarów) i cyjan zarezerwowany wyłącznie dla danych na żywo. Hierarchię robi
 * wielkość i odstęp, nie linie. Liczby w tabelach zawsze krojem o stałej szerokości, żeby nie skakały.
 */

/** Saira Semi Condensed — techniczny krój nagłówków, spokrewniony z opisami na zegarach. */
val Display = FontFamily(
    Font(R.font.saira_semicondensed_semibold, FontWeight.SemiBold),
    Font(R.font.saira_semicondensed_bold, FontWeight.Bold),
)

/** Barlow — cały tekst do czytania i opisy przycisków. */
val Body = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal),
    Font(R.font.barlow_medium, FontWeight.Medium),
    Font(R.font.barlow_semibold, FontWeight.SemiBold),
)

/** JetBrains Mono — wszystkie liczby, adresy i wartości pomiarowe. */
val Mono = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
)

// ---------------------------------------------------------------- paleta
/**
 * Czy obowiązuje wariant ciemny. Ustawia to [VagTheme]; czytają kolory stanu poniżej, bo są używane także poza
 * funkcjami @Composable (np. wybór koloru według wyniku sum), a na jasnym tle muszą być ciemniejsze.
 */
internal var darkPalette by mutableStateOf(true)

private val Amber = Color(0xFFFFB224)

/** Cyjan: wyłącznie dane na żywo i ślad z logu. */
val Live: Color get() = if (darkPalette) Color(0xFF3FD0F5) else Color(0xFF00708C)

val OkGreen: Color get() = if (darkPalette) Color(0xFF4ADE80) else Color(0xFF137A3E)

/** Ostrzeżenie: pomarańcz, wyraźnie inny niż bursztyn koloru wiodącego. */
val WarnAmber: Color get() = if (darkPalette) Color(0xFFFF9A4D) else Color(0xFFA84300)
val FailRed: Color get() = if (darkPalette) Color(0xFFFF6B63) else Color(0xFFC02A22)

/**
 * Obwódka zaznaczenia w siatce mapy. Osobny kolor, bo w edytorze trzeba rozróżnić trzy rzeczy naraz:
 * biały pierścień (komórka na żywo), cyjan [Live] (kursor śladu z logu) i zaznaczenie. Bursztyn odpada,
 * bo zlewa się z żółtymi komórkami mapy ciepła.
 */
val SelectionBlue = Color(0xFF4F9CF7)

/** Tekst drugiego planu: opisy, jednostki, adresy. */
val Muted: Color get() = if (darkPalette) Color(0xFF93A1B1) else Color(0xFF56616D)

private val DarkScheme = darkColorScheme(
    primary = Amber,
    onPrimary = Color(0xFF1D1300),
    primaryContainer = Color(0xFF3A2A0B),
    onPrimaryContainer = Color(0xFFFFD58A),
    secondary = Color(0xFF3FD0F5),
    onSecondary = Color(0xFF00242E),
    secondaryContainer = Color(0xFF3A2A0B),
    onSecondaryContainer = Color(0xFFFFD58A),
    background = Color(0xFF090C10),
    onBackground = Color(0xFFEDF1F5),
    surface = Color(0xFF13181F),
    onSurface = Color(0xFFEDF1F5),
    surfaceVariant = Color(0xFF1F2731),
    onSurfaceVariant = Color(0xFF93A1B1),
    outline = Color(0xFF36424F),
    outlineVariant = Color(0xFF26303A),
    error = Color(0xFFFF6B63),
    onError = Color(0xFF2A0000),
    surfaceContainerHighest = Color(0xFF26303A),
    surfaceContainerHigh = Color(0xFF1A2028),
    surfaceContainer = Color(0xFF13181F),
)

/*
 * Wariant jasny istnieje dla pracy w pełnym słońcu: białe płyty na chłodnej szarości, akcent przyciemniony do
 * wypalonego pomarańczu, żeby zachował kontrast.
 */
private val LightScheme = lightColorScheme(
    primary = Color(0xFFA64B00),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFE3C7),
    onPrimaryContainer = Color(0xFF4A2100),
    secondary = Color(0xFF00708C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFFE3C7),
    onSecondaryContainer = Color(0xFF4A2100),
    background = Color(0xFFE9EDF1),
    onBackground = Color(0xFF11161C),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF11161C),
    surfaceVariant = Color(0xFFE9EDF1),
    onSurfaceVariant = Color(0xFF56616D),
    outline = Color(0xFFB4BEC8),
    outlineVariant = Color(0xFFD5DCE3),
    error = Color(0xFFC02A22),
    surfaceContainerHighest = Color(0xFFDDE3E9),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
)

/** Czy aktywny jest wariant ciemny — komponenty dobierają po tym kolory spoza schematu. */
@Composable
fun isDark(): Boolean = isSystemInDarkTheme()

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),   // pola tekstowe
    small = RoundedCornerShape(12.dp),        // plakietki wyboru
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),   // okna dialogowe
)

private val AppTypography = Typography(
    headlineMedium = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 34.sp),
    headlineSmall = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 26.sp),
    // nagłówek ekranu
    titleLarge = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 32.sp),
    // tytuł karty
    titleMedium = TextStyle(fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 23.sp),
    titleSmall = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = Body, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontFamily = Body, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 21.sp),
    // Bez `color`: ten styl jest używany w obu wariantach. Kolor dobierają miejsca użycia (zwykle onSurfaceVariant).
    bodySmall = TextStyle(fontFamily = Body, fontWeight = FontWeight.Normal, fontSize = 13.5.sp, lineHeight = 19.sp),
    labelLarge = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp, lineHeight = 19.sp),
    labelMedium = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 17.sp),
    labelSmall = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
)

/** Styl każdej liczby w aplikacji: stała szerokość znaku, żeby wartość nie drgała przy zmianie. */
val NumberStyle = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Medium, fontSize = 13.sp)

/** Duży odczyt wartości (podgląd na żywo): cyfry tabelaryczne, więc też nie skacze. */
val ReadoutStyle = TextStyle(
    fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 28.sp,
    fontFeatureSettings = "tnum",
)

/** Drobny tekst techniczny: adresy, numery części, zrzut szesnastkowy. */
val TechStyle: TextStyle
    get() = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Normal, fontSize = 11.5.sp, lineHeight = 16.sp, color = Muted)

@Composable
fun VagTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    if (darkPalette != dark) darkPalette = dark
    MaterialTheme(
        colorScheme = if (dark) DarkScheme else LightScheme,
        shapes = AppShapes,
        typography = AppTypography,
    ) {
        // Domyślne 48 dp rozpycha rzędy plakietek; 42 dp nadal wygodnie trafia się palcem.
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 42.dp, content = content)
    }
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
