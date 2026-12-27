package dev.bookah.pdf.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bookah.pdf.app
import dev.bookah.pdf.design.SchemeTokens
import dev.bookah.pdf.design.ThemeCatalog
import dev.bookah.pdf.design.ThemeColors

/** Maps the chosen family onto Material 3. Light or dark is set for the whole app by the system (see [App.setLook]). */
@Composable
fun BookahTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val familyId by context.app.themeId.collectAsStateWithLifecycle(ThemeCatalog.DEFAULT_ID)
    val dark = isSystemInDarkTheme()
    val family = ThemeCatalog.get(familyId)
    val t: ThemeColors = if (dark) family.dark else family.light
    // every derived colour comes from the design package, where ThemeContrastTest checks the text drawn on it
    val d = SchemeTokens.of(family, dark)
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        background = t.bg, onBackground = t.text,
        surface = t.surface, onSurface = t.text, onSurfaceVariant = t.textMuted,
        surfaceContainer = t.raised, surfaceContainerHigh = t.surface3, surfaceContainerLow = t.sidebar,
        // the roles Material would otherwise fill with its own purple: the lifted reorder row, switch tracks, dialogs' deepest layer
        surfaceVariant = t.surface3, surfaceContainerHighest = t.surface3, surfaceContainerLowest = t.bg,
        primary = t.accent, onPrimary = t.onAccent,
        // the "done" swipe background
        primaryContainer = d.accentTint, onPrimaryContainer = t.text,
        secondary = t.secondary, onSecondary = t.onSecondary,
        // selected drawer item and chips: a 20% tint of the secondary accent (docs/design-spec.md 3.2)
        secondaryContainer = d.chipSelected, onSecondaryContainer = t.text,
        // the Undo bar
        inverseSurface = d.inverseSurface, inverseOnSurface = d.inverseText, inversePrimary = d.inverseAccent,
        // the edge of a text field or an outlined button must be seen (3:1 for controls): the muted ink, not the faint hairline
        outline = t.textMuted, outlineVariant = t.border,
        error = t.danger,
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
