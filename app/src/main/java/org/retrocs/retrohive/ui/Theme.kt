package org.retrocs.retrohive.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * The three dark Catppuccin flavours, and which one this device wears.
 *
 * The web client has been Mocha from the start - the hex values in its
 * stylesheet are the flavour, not something chosen to resemble it - so Mocha is
 * the default here and the three applications look like one.
 *
 * Only the dark three. Latte is the light flavour and would need every screen
 * checked against it; shipping it untested to fill out a menu would be offering
 * a theme nobody had looked at.
 */
enum class Flavour(
    val slug: String,
    val label: String,
    val note: String,
    /** Which scheme it belongs to, for grouping the picker. */
    val family: String,
    /**
     * Which way round the system controls should be drawn.
     *
     * Not cosmetic: a dark Material scheme on a light palette gives white system
     * text on a near-white page, and this is what a keyboard, a date picker and
     * a context menu read - none of which take their colours from the palette.
     */
    val isLight: Boolean = false,
) {
    LATTE("latte", "Latte", "Light", "Catppuccin", isLight = true),
    FRAPPE("frappe", "Frappé", "Softest dark", "Catppuccin"),
    MACCHIATO("macchiato", "Macchiato", "Between the two", "Catppuccin"),
    MOCHA("mocha", "Mocha", "Darkest", "Catppuccin"),

    // Three others that are published schemes with canonical values rather than
    // approximations of a look. A theme invented here would be a fourth thing to
    // maintain and nobody's idea of Nord.
    NORD("nord", "Nord", "Arctic, blue-grey", "Nord"),
    GRUVBOX("gruvbox", "Gruvbox", "Warm, retro", "Gruvbox"),
    SOLARIZED("solarized", "Solarized", "The old standard", "Solarized"),

    // Six more, on the same rule: each is a published scheme with canonical
    // values, so the purple is Dracula's purple rather than a guess at it.
    DRACULA("dracula", "Dracula", "Purple, high contrast", "Dracula"),
    TOKYO_NIGHT("tokyo-night", "Tokyo Night", "Near-navy, blue", "Tokyo Night"),
    // Rosé Pine ships a dark and a light under one name, the way Catppuccin
    // ships four - grouped rather than listed as two schemes sharing a word.
    ROSE_PINE("rose-pine", "Rosé Pine", "Muted, dusky", "Rosé Pine"),
    ROSE_PINE_DAWN("rose-pine-dawn", "Dawn", "Light, warm", "Rosé Pine", isLight = true),
    EVERFOREST("everforest", "Everforest", "Green-grey, gentle", "Everforest"),
    ONE_DARK("one-dark", "One Dark", "The editor one", "One Dark");

    companion object {
        /** An unrecognised value falls back rather than throwing, so a flavour
         *  removed in a later version does not strand somebody on a blank screen. */
        fun from(slug: String?): Flavour = entries.firstOrNull { it.slug == slug } ?: MOCHA
    }

    val palette: Palette
        get() = when (this) {
            LATTE -> Palette.Latte
            FRAPPE -> Palette.Frappe
            MACCHIATO -> Palette.Macchiato
            MOCHA -> Palette.Mocha
            DRACULA -> Palette.Dracula
            TOKYO_NIGHT -> Palette.TokyoNight
            ROSE_PINE -> Palette.RosePine
            ROSE_PINE_DAWN -> Palette.RosePineDawn
            EVERFOREST -> Palette.Everforest
            ONE_DARK -> Palette.OneDark
            NORD -> Palette.Nord
            GRUVBOX -> Palette.Gruvbox
            SOLARIZED -> Palette.Solarized
        }
}

/**
 * One flavour's colours.
 *
 * Named for what they are used for rather than for the colour, which is what
 * makes three palettes interchangeable: `surface` is a card whatever shade the
 * flavour makes it, and a screen written against `red` would have to be
 * rewritten to change flavour.
 */
data class Palette(
    val base: Color,        // the page
    val mantle: Color,      // bars and grouped backgrounds
    val crust: Color,       // the deepest, for wells
    val surface: Color,     // a card or a field
    val surfaceAlt: Color,  // a card on a card
    val line: Color,        // borders and rules
    val text: Color,        // ordinary text
    val dim: Color,         // secondary text
    val faint: Color,       // labels, placeholders
    val accent: Color,      // the tint: buttons, selection
    val accentAlt: Color,   // a second accent
    val warn: Color,
    val bad: Color,
    val good: Color,
) {
    companion object {
        /**
         * Catppuccin Latte, the light flavour.
         *
         * The names still mean what they mean - `base` is the page, `crust` is
         * the deepest - so here `crust` is the darkest of the three rather than
         * the lightest. A palette named for use rather than for colour is what
         * lets a light scheme be the same shape as a dark one.
         */
        val Latte = Palette(
            base = Color(0xFFEFF1F5), mantle = Color(0xFFE6E9EF), crust = Color(0xFFDCE0E8),
            surface = Color(0xFFFFFFFF), surfaceAlt = Color(0xFFE6E9EF), line = Color(0xFFBCC0CC),
            text = Color(0xFF4C4F69), dim = Color(0xFF5C5F77), faint = Color(0xFF8C8FA1),
            accent = Color(0xFF8839EF), accentAlt = Color(0xFF179299),
            warn = Color(0xFFDF8E1D), bad = Color(0xFFD20F39), good = Color(0xFF40A02B),
        )

        /** Nord. Polar Night for the backgrounds, Snow Storm for the text, Frost
         *  for the accent - the scheme's own names for its own groups, which is
         *  why the greys are cool rather than neutral. */
        /** Dracula. The official palette - background, current line, foreground,
         *  comment, and the six accents. */
        val Dracula = Palette(
            base = Color(0xFF282A36), mantle = Color(0xFF22232E), crust = Color(0xFF1D1E26),
            surface = Color(0xFF343746), surfaceAlt = Color(0xFF44475A), line = Color(0xFF4D5066),
            text = Color(0xFFF8F8F2), dim = Color(0xFFC8C8D0), faint = Color(0xFF6272A4),
            accent = Color(0xFFBD93F9), accentAlt = Color(0xFFFF79C6),
            warn = Color(0xFFFFB86C), bad = Color(0xFFFF5555), good = Color(0xFF50FA7B),
        )

        /** Tokyo Night. The near-navy base is what separates it from every
         *  other dark theme. */
        val TokyoNight = Palette(
            base = Color(0xFF1A1B26), mantle = Color(0xFF16161E), crust = Color(0xFF13131A),
            surface = Color(0xFF24283B), surfaceAlt = Color(0xFF2F334D), line = Color(0xFF3B4261),
            text = Color(0xFFC0CAF5), dim = Color(0xFFA9B1D6), faint = Color(0xFF565F89),
            accent = Color(0xFF7AA2F7), accentAlt = Color(0xFFBB9AF7),
            warn = Color(0xFFE0AF68), bad = Color(0xFFF7768E), good = Color(0xFF9ECE6A),
        )

        /** Rosé Pine. Base, surface and overlay are its own three backgrounds,
         *  and iris is its accent. */
        val RosePine = Palette(
            base = Color(0xFF191724), mantle = Color(0xFF15131F), crust = Color(0xFF110F1A),
            surface = Color(0xFF1F1D2E), surfaceAlt = Color(0xFF26233A), line = Color(0xFF403D52),
            text = Color(0xFFE0DEF4), dim = Color(0xFF908CAA), faint = Color(0xFF6E6A86),
            accent = Color(0xFFC4A7E7), accentAlt = Color(0xFFEBBCBA),
            warn = Color(0xFFF6C177), bad = Color(0xFFEB6F92), good = Color(0xFF9CCFD8),
        )

        /** Rosé Pine Dawn. The light one - Latte is cool and Solarized is
         *  yellow, and this is neither. */
        val RosePineDawn = Palette(
            base = Color(0xFFFAF4ED), mantle = Color(0xFFFFFAF3), crust = Color(0xFFF2E9E1),
            surface = Color(0xFFFFFAF3), surfaceAlt = Color(0xFFF2E9E1), line = Color(0xFFDFDAD9),
            text = Color(0xFF575279), dim = Color(0xFF797593), faint = Color(0xFF9893A5),
            accent = Color(0xFF907AA9), accentAlt = Color(0xFFD7827E),
            warn = Color(0xFFEA9D34), bad = Color(0xFFB4637A), good = Color(0xFF286983),
        )

        /** Everforest Dark, medium. Designed to be easy on the eyes rather than
         *  to look like anything. */
        val Everforest = Palette(
            base = Color(0xFF2D353B), mantle = Color(0xFF272E33), crust = Color(0xFF232A2E),
            surface = Color(0xFF343F44), surfaceAlt = Color(0xFF3D484D), line = Color(0xFF4F585E),
            text = Color(0xFFD3C6AA), dim = Color(0xFFA7AC9E), faint = Color(0xFF859289),
            accent = Color(0xFFA7C080), accentAlt = Color(0xFF83C092),
            warn = Color(0xFFDBBC7F), bad = Color(0xFFE67E80), good = Color(0xFF7FBBB3),
        )

        /** One Dark. Atom's, and the one most people have seen without knowing
         *  its name. */
        val OneDark = Palette(
            base = Color(0xFF282C34), mantle = Color(0xFF23272E), crust = Color(0xFF1E2227),
            surface = Color(0xFF31363F), surfaceAlt = Color(0xFF3E4451), line = Color(0xFF4B5263),
            text = Color(0xFFABB2BF), dim = Color(0xFF9199A8), faint = Color(0xFF5C6370),
            accent = Color(0xFF61AFEF), accentAlt = Color(0xFFC678DD),
            warn = Color(0xFFE5C07B), bad = Color(0xFFE06C75), good = Color(0xFF98C379),
        )

        val Nord = Palette(
            base = Color(0xFF2E3440), mantle = Color(0xFF292E39), crust = Color(0xFF242933),
            surface = Color(0xFF3B4252), surfaceAlt = Color(0xFF434C5E), line = Color(0xFF4C566A),
            text = Color(0xFFECEFF4), dim = Color(0xFFD8DEE9), faint = Color(0xFF9AA5B8),
            accent = Color(0xFF88C0D0), accentAlt = Color(0xFF8FBCBB),
            warn = Color(0xFFEBCB8B), bad = Color(0xFFBF616A), good = Color(0xFFA3BE8C),
        )

        /** Gruvbox Dark, medium contrast. The warm one - the backgrounds are
         *  brown rather than grey, which is the whole point of it. */
        val Gruvbox = Palette(
            base = Color(0xFF282828), mantle = Color(0xFF1D2021), crust = Color(0xFF141617),
            surface = Color(0xFF3C3836), surfaceAlt = Color(0xFF504945), line = Color(0xFF665C54),
            text = Color(0xFFEBDBB2), dim = Color(0xFFD5C4A1), faint = Color(0xFFA89984),
            accent = Color(0xFFD3869B), accentAlt = Color(0xFF8EC07C),
            warn = Color(0xFFFABD2F), bad = Color(0xFFFB4934), good = Color(0xFFB8BB26),
        )

        /** Solarized Dark. The oldest of these by a decade, and the one whose
         *  values were chosen for measured contrast rather than by eye - which is
         *  why its text is deliberately not white. */
        val Solarized = Palette(
            base = Color(0xFF002B36), mantle = Color(0xFF00252E), crust = Color(0xFF001F27),
            surface = Color(0xFF073642), surfaceAlt = Color(0xFF0B4653), line = Color(0xFF18606F),
            text = Color(0xFFEEE8D5), dim = Color(0xFF93A1A1), faint = Color(0xFF839496),
            accent = Color(0xFF2AA198), accentAlt = Color(0xFF859900),
            warn = Color(0xFFB58900), bad = Color(0xFFDC322F), good = Color(0xFF859900),
        )

        val Mocha = Palette(
            base = Color(0xFF1E1E2E), mantle = Color(0xFF181825), crust = Color(0xFF11111B),
            surface = Color(0xFF262637), surfaceAlt = Color(0xFF313244), line = Color(0xFF3B3B52),
            text = Color(0xFFCDD6F4), dim = Color(0xFFA6ADC8), faint = Color(0xFF7F849C),
            accent = Color(0xFFCBA6F7), accentAlt = Color(0xFF94E2D5),
            warn = Color(0xFFF9E2AF), bad = Color(0xFFF38BA8), good = Color(0xFFA6E3A1),
        )
        val Macchiato = Palette(
            base = Color(0xFF24273A), mantle = Color(0xFF1E2030), crust = Color(0xFF181926),
            surface = Color(0xFF363A4F), surfaceAlt = Color(0xFF494D64), line = Color(0xFF5B6078),
            text = Color(0xFFCAD3F5), dim = Color(0xFFB8C0E0), faint = Color(0xFF8087A2),
            accent = Color(0xFFC6A0F6), accentAlt = Color(0xFF8BD5CA),
            warn = Color(0xFFEED49F), bad = Color(0xFFED8796), good = Color(0xFFA6DA95),
        )
        val Frappe = Palette(
            base = Color(0xFF303446), mantle = Color(0xFF292C3C), crust = Color(0xFF232634),
            surface = Color(0xFF414559), surfaceAlt = Color(0xFF51576D), line = Color(0xFF626880),
            text = Color(0xFFC6D0F5), dim = Color(0xFFB5BFE2), faint = Color(0xFF838BA7),
            accent = Color(0xFFCA9EE6), accentAlt = Color(0xFF81C8BE),
            warn = Color(0xFFE5C890), bad = Color(0xFFE78284), good = Color(0xFFA6D189),
        )
    }
}

/**
 * The flavour as a Material scheme.
 *
 * Mapped rather than themed by hand at each call site: every Material component
 * already reads `colorScheme`, so a dropdown, a segmented button and a text field
 * follow the flavour without being told about it individually.
 *
 * `darkColorScheme` in every case, because all three flavours are dark. Letting
 * it follow the system would give light Material defaults on a Catppuccin
 * background - the one combination none of the three was designed for.
 */
fun Palette.toColorScheme(isLight: Boolean = false): ColorScheme {
    // `onPrimary` and `onError` sit *on* the accent, so they take the page's
    // deepest colour on a dark scheme and its lightest on a light one - `crust`
    // is the darkest grey in a dark palette and the darkest in a light one too,
    // which is right for text on a coloured button either way except when the
    // accent is itself dark. Latte's accent is a deep purple, so white.
    val onAccent = if (isLight) Color.White else crust

    return if (isLight) {
        lightColorScheme(
            primary = accent, onPrimary = onAccent,
            secondary = accentAlt, onSecondary = onAccent,
            background = base, onBackground = text,
            surface = surface, onSurface = text,
            surfaceVariant = surfaceAlt, onSurfaceVariant = dim,
            surfaceContainer = mantle,
            surfaceContainerHigh = surfaceAlt,
            surfaceContainerHighest = surfaceAlt,
            surfaceContainerLow = mantle,
            surfaceContainerLowest = surface,
            outline = line, outlineVariant = line,
            // `good` had nowhere to go, so a screen wanting it had to reach past
            // the colour scheme for the palette - and the value-history chart on
            // an entry needs it, for the purchase line and for a gain. Material
            // has no "good"; tertiary is the slot nothing else here uses, so it
            // carries it rather than a second lookup existing beside this one.
            tertiary = good, onTertiary = onAccent,
            error = bad, onError = onAccent,
        )
    } else {
        darkColorScheme(
            primary = accent, onPrimary = onAccent,
            secondary = accentAlt, onSecondary = onAccent,
            background = base, onBackground = text,
            surface = surface, onSurface = text,
            surfaceVariant = surfaceAlt, onSurfaceVariant = dim,
            // The bar and anything raised above the page. Material derives
            // several container colours from these, which is why they are set
            // rather than left to be tinted from `primary` - a purple-tinted bar
            // is Material's idea, not Catppuccin's.
            surfaceContainer = mantle,
            surfaceContainerHigh = surfaceAlt,
            surfaceContainerHighest = surfaceAlt,
            surfaceContainerLow = mantle,
            surfaceContainerLowest = crust,
            outline = line, outlineVariant = line,
            // `good` had nowhere to go, so a screen wanting it had to reach past
            // the colour scheme for the palette - and the value-history chart on
            // an entry needs it, for the purchase line and for a gain. Material
            // has no "good"; tertiary is the slot nothing else here uses, so it
            // carries it rather than a second lookup existing beside this one.
            tertiary = good, onTertiary = onAccent,
            error = bad, onError = onAccent,
        )
    }
}

@Composable
fun RetroHiveTheme(flavour: Flavour, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = flavour.palette.toColorScheme(flavour.isLight),
        content = content,
    )
}
