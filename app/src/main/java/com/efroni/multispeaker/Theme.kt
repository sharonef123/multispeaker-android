package com.efroni.multispeaker

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** צבעי המותג, לקוחים מהלוגו של Efroni Projects. */
object Brand {
    val Navy0 = Color(0xFF050D22)
    val Navy1 = Color(0xFF0B2A5B)
    val Cyan = Color(0xFF38BDF8)
    val Violet = Color(0xFFA78BFA)
    val Mint = Color(0xFF5EEAD4)
    val Text = Color(0xFFE6F0FF)
    val Background = Brush.verticalGradient(listOf(Navy0, Color(0xFF081B40), Navy1))
    val Accent = Brush.horizontalGradient(listOf(Cyan, Violet, Mint))
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Brand.Cyan, onPrimary = Brand.Navy0,
            secondary = Brand.Violet, tertiary = Brand.Mint,
            background = Brand.Navy0, onBackground = Brand.Text,
            surface = Color(0xFF0E1B3D), onSurface = Brand.Text,
            surfaceVariant = Color(0xFF16284F), onSurfaceVariant = Color(0xFFB6C8E8),
            primaryContainer = Color(0xFF123B73), onPrimaryContainer = Brand.Text,
            error = Color(0xFFFF8A8A)
        ),
        content = content
    )
}

/** כרטיס "זכוכית": רקע שקוף למחצה וגבול בגרדיאנט המותג. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (highlight) Brand.Cyan.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f)
        ),
        border = BorderStroke(1.dp, if (highlight) Brand.Accent else Brush.horizontalGradient(
            listOf(Brand.Cyan.copy(alpha = 0.35f), Brand.Violet.copy(alpha = 0.35f))
        ))
    ) { Column(Modifier.padding(14.dp), content = content) }
}
