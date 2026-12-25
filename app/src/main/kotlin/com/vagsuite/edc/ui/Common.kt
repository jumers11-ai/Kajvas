package com.vagsuite.edc.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/*
 * Wspólne elementy interfejsu. Wszystkie ekrany budują się wyłącznie z nich, żeby aplikacja wyglądała jak jedno
 * urządzenie, a nie jak zbiór osobnych okien.
 */

private val PanelShape = RoundedCornerShape(22.dp)
private val ButtonShape = RoundedCornerShape(14.dp)

/**
 * Panel z nagłówkiem — podstawowy blok każdego ekranu.
 *
 * Zwykły panel nie ma ramki ani paska: oddziela go od tła jasność i odstęp. Panel z akcentem ostrzeżenia lub
 * błędu jest za to cały podbarwiony, żeby nie dało się go przewinąć jak kolejnej sekcji.
 */
@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    accent: Color = MaterialTheme.colorScheme.primary,
    trailing: @Composable (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val surface = MaterialTheme.colorScheme.surface
    val alert = accent == FailRed || accent == WarnAmber
    val plain = accent == MaterialTheme.colorScheme.primary || accent == MaterialTheme.colorScheme.outline
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(PanelShape)
            .background(if (alert) lerp(surface, accent, 0.13f) else surface)
            .padding(horizontal = 18.dp, vertical = 16.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!plain) {
                Box(Modifier.padding(end = 9.dp).size(8.dp).clip(CircleShape).background(accent))
            }
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = if (alert) accent else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (trailing != null) trailing()
        }
        content()
    }
}

/** Etykieta po lewej, wartość po prawej. Wartość zawsze krojem o stałej szerokości. */
@Composable
fun KeyValue(label: String, value: String, mono: Boolean = true, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
        Text(value, style = if (mono) NumberStyle else MaterialTheme.typography.bodyMedium, color = valueColor)
    }
}

/**
 * Objaśnienie drugiego planu: dwa wiersze, reszta po dotknięciu. Tylko do tekstów, które tłumaczą — ostrzeżenia
 * i skutki działań mają być widoczne w całości, więc idą zwykłym [Text].
 */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    var cut by remember { mutableStateOf(false) }
    Column(modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = cut || open) { open = !open }) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (open) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!open) cut = it.hasVisualOverflow },
        )
        if (cut || open) {
            Text(
                if (open) "Zwiń" else "Czytaj dalej",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** Duży odczyt: nazwa u góry, wartość z jednostką pod spodem — do podglądu na żywo. */
@Composable
fun Readout(name: String, value: String, unit: String, color: Color = Live, modifier: Modifier = Modifier) {
    Column(modifier.padding(vertical = 2.dp)) {
        Text(name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = ReadoutStyle, color = color)
            if (unit.isNotBlank()) {
                Text(
                    " $unit",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 3.dp),
                )
            }
        }
    }
}

/**
 * Wskaźnik łukowy jednego kanału. [min] i [max] to zakres widziany od startu odczytu, a nie zakres fabryczny —
 * aplikacja zakresu fabrycznego nie zna, więc podpisuje oba końce łuku liczbami.
 */
@Composable
fun GaugeTile(
    name: String,
    value: String,
    unit: String,
    fraction: Float,
    min: String,
    max: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val shown by animateFloatAsState(fraction.coerceIn(0f, 1f), label = "wskaźnik")
    val track = MaterialTheme.colorScheme.outlineVariant
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(126.dp, 104.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val w = 9.dp.toPx()
                val d = size.width - w
                val at = Offset(w / 2f, w / 2f)
                val arc = Size(d, d)
                val pen = Stroke(width = w, cap = StrokeCap.Round)
                drawArc(track, 150f, 240f, false, at, arc, style = pen)
                if (shown > 0.004f) drawArc(color, 150f, 240f * shown, false, at, arc, style = pen)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 14.dp)) {
                Text(value, style = ReadoutStyle, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                Text(unit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(min, style = TechStyle)
            Text(max, style = TechStyle)
        }
        Text(
            name,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** Kafelek z liczbą i podpisem — trzy najważniejsze fakty o otwartym pliku. */
@Composable
fun StatTile(value: String, label: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 14.dp, vertical = 11.dp),
    ) {
        Text(value, style = ReadoutStyle, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

/** Kafelek przejścia do innego ekranu: ikona i nazwa. */
@Composable
fun NavTile(icon: AppIcon, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 13.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AppIconView(icon, MaterialTheme.colorScheme.primary)
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 7.dp),
        )
    }
}

/** Kolorowa plakietka stanu: „Połączono", „Sumy OK", „Odczyt". */
@Composable
fun StatusPill(text: String, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.15f))
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Text(
            text.replaceFirstChar { it.uppercase() },
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(start = 7.dp),
        )
    }
}

/** Lampka stanu: wypełniona z poświatą, gdy aktywna; pusta obwódka, gdy nie. */
@Composable
fun StatusLamp(on: Boolean, color: Color = OkGreen, modifier: Modifier = Modifier) {
    Box(
        modifier.size(16.dp).clip(CircleShape).background(if (on) color.copy(alpha = 0.25f) else Color.Transparent),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(if (on) color else Color.Transparent)
                .border(1.5.dp, if (on) color else MaterialTheme.colorScheme.outline, CircleShape),
        )
    }
}

/** Pasek postępu. */
@Composable
fun ProgressBar(percent: Int, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    val p by animateFloatAsState(percent.coerceIn(0, 100) / 100f, label = "postęp")
    Box(
        modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        if (p > 0f) {
            Box(Modifier.fillMaxWidth(p).height(10.dp).clip(CircleShape).background(color))
        }
    }
}

/** Główna akcja ekranu lub karty: pełny kolor wiodący. */
@Composable
fun PrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = ButtonShape,
        colors = colors,
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 9.dp),
        content = content,
    )
}

/** Akcja drugorzędna: spokojna płytka bez ramki. */
@Composable
fun SoftButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = ButtonShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = scheme.surfaceVariant,
            contentColor = scheme.onSurface,
            disabledContainerColor = scheme.surfaceVariant.copy(alpha = 0.45f),
            disabledContentColor = scheme.onSurface.copy(alpha = 0.35f),
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
        content = content,
    )
}

/** Przycisk akcji groźnej (zapis do sterownika, usunięcie) — czerwony, żeby nie dało się go pomylić. */
@Composable
fun DangerButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = ButtonShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = FailRed,
            contentColor = if (isDark()) Color(0xFF2A0000) else Color.White,
        ),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 9.dp),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

/** Nagłówek ekranu: tytuł, opis pod nim i miejsce na plakietkę stanu po prawej. */
@Composable
fun ScreenHeader(title: String, subtitle: String? = null, trailing: @Composable (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 18.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (trailing != null) trailing()
    }
}

/** Pusty stan: po co ten ekran i co trzeba zrobić, żeby się zapełnił. */
@Composable
fun EmptyState(text: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (actionLabel != null && onAction != null) {
            PrimaryButton(onClick = onAction, modifier = Modifier.padding(top = 12.dp)) {
                Text(actionLabel, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/**
 * Okno z pytaniem lub komunikatem — zastępuje wszystkie MessageBox-y z wersji na Windows.
 * [destructive] barwi przycisk potwierdzenia na czerwono.
 */
@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String = "OK",
    dismissLabel: String? = "Anuluj",
    destructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(message, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    confirmLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (destructive) FailRed else MaterialTheme.colorScheme.primary,
                )
            }
        },
        dismissButton = dismissLabel?.let {
            { TextButton(onClick = onDismiss) { Text(it, style = MaterialTheme.typography.labelLarge) } }
        },
    )
}
