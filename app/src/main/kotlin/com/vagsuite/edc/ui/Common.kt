package com.vagsuite.edc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Wspólne elementy interfejsu. Wszystkie ekrany budują się wyłącznie z nich, żeby aplikacja wyglądała jak jedno
 * urządzenie, a nie jak zbiór osobnych okien.
 */

/** Zaokrąglenie paneli: wyraźne, ale nie „bąbelkowe" — to ma wyglądać jak płyta przyrządu. */
private val PanelShape = RoundedCornerShape(10.dp)

/**
 * Panel z nagłówkiem — podstawowy blok każdego ekranu.
 *
 * Nagłówek ma własne, jaśniejsze tło i cienką bursztynową krechę z lewej, dzięki czemu przy przewijaniu
 * od razu widać, gdzie zaczyna się kolejna sekcja, nawet w słońcu.
 */
@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    accent: Color = MaterialTheme.colorScheme.primary,
    trailing: @Composable (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 5.dp)
            .clip(PanelShape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline, PanelShape),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(start = 0.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .width(3.dp)
                    .height(30.dp)
                    .background(accent),
            )
            Text(
                title.uppercase(),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(start = 10.dp, top = 7.dp, bottom = 7.dp).weight(1f),
            )
            if (trailing != null) trailing()
        }
        Column(Modifier.padding(12.dp)) { content() }
    }
}

/** Etykieta po lewej, wartość po prawej. Wartość zawsze krojem o stałej szerokości. */
@Composable
fun KeyValue(label: String, value: String, mono: Boolean = true, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (mono) {
            Text(value, style = NumberStyle, color = valueColor)
        } else {
            Text(value, style = MaterialTheme.typography.bodyMedium, color = valueColor)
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
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
            }
        }
    }
}

/** Kolorowa plakietka stanu: „POŁĄCZONO", „SUMY OK", „ODCZYT". */
@Composable
fun StatusPill(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = color)
    }
}

/** Lampka stanu: wypełniona, gdy aktywna; pusta obwódka, gdy nie. */
@Composable
fun StatusLamp(on: Boolean, color: Color = OkGreen, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(10.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(if (on) color else Color.Transparent)
            .border(1.dp, if (on) color else MaterialTheme.colorScheme.outline, RoundedCornerShape(5.dp)),
    )
}

/** Pasek postępu w stylu przyrządu: prostokątny, z wyraźną krawędzią. */
@Composable
fun ProgressBar(percent: Int, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    val p = percent.coerceIn(0, 100)
    Box(
        modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp)),
    ) {
        if (p > 0) {
            Box(
                Modifier
                    .fillMaxWidth(p / 100f)
                    .height(8.dp)
                    .background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.75f), color))),
            )
        }
    }
}

/** Przycisk akcji groźnej (zapis do sterownika, usunięcie) — czerwony, żeby nie dało się go pomylić. */
@Composable
fun DangerButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = FailRed,
            contentColor = Color(0xFF2A0000),
        ),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

/** Nagłówek ekranu: tytuł, opis pod nim i miejsce na plakietkę stanu po prawej. */
@Composable
fun ScreenHeader(title: String, subtitle: String? = null, trailing: @Composable (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            Button(onClick = onAction, modifier = Modifier.padding(top = 12.dp)) {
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
