package dev.omalauncher.ui

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.theme.ColorSpec
import dev.omalauncher.theme.Style

/** `#rrggbb` or `#aarrggbb` as a color; null if it isn't one. */
fun hexColor(hex: String?): Color? {
    val h = hex?.trim()?.removePrefix("#") ?: return null
    val v = h.toLongOrNull(16) ?: return null
    return when (h.length) {
        6 -> Color(0xFF000000 or v)
        8 -> Color(v)
        else -> null
    }
}

/**
 * Google's interface font, Google Sans Flex (SIL OFL 1.1), as Google's own apps use it (../docs/DESIGN_SYSTEM.md). One variable
 * font file; each weight is an instance of it.
 */
@OptIn(ExperimentalTextApi::class)
val GoogleSans =
    FontFamily(
        listOf(300, 400, 500, 600, 700, 800).map { w ->
            Font(R.font.google_sans_flex, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
        },
    )

/** GNOME's monospace font, Adwaita Mono (Iosevka made to match Inter, SIL OFL 1.1): terminal output and widgets. */
val AdwaitaMono = FontFamily(Font(R.font.adwaita_mono, FontWeight.Normal))

/**
 * A theme's colors, parsed once when it's applied rather than on every read. The launcher
 * looks like a GNOME app (libadwaita): Adwaita's window, card and text colors, light or dark
 * as the theme is, around the theme's accent. The theme's own colors stay in [named].
 */
@Immutable
class ThemePalette(
    colors: Map<String, String>,
) {
    /** Every color from the theme's colors.toml by name (accent, red, yellow, ...). */
    val named: Map<String, Color> = colors.mapNotNull { (k, v) -> hexColor(v)?.let { k to it } }.toMap()

    val isLight = colors["mode"] == "light"

    // Neutral greys, nearly black, as minimal launchers draw themselves; laid out as libadwaita's window, cards and popovers.

    /** The window. */
    val background = if (isLight) Color(0xFFF5F5F5) else Color(0xFF101010)

    /** Cards, fields, buttons and lists on the window, opaque. */
    val surface = if (isLight) Color(0xFFFFFFFF) else Color(0xFF1A1A1A)

    /** Menus and dialogs, which float above everything. */
    val popover = if (isLight) Color(0xFFFFFFFF) else Color(0xFF1F1F1F)
    val overlay = background.copy(alpha = 0.9f)
    val foreground = if (isLight) Color(0xFF1A1A1A) else Color(0xFFF2F2F2)

    /** Secondary text, as GNOME's dim labels: the foreground at 55%. */
    val muted = foreground.copy(alpha = 0.55f)

    /** GNOME's accent color is the theme's. */
    val accent = named["accent"] ?: Color(0xFF3584E4)

    /** Text and icons on an [accent] fill. */
    val onAccent = if (accent.luminance() > 0.5f) Color(0xCC000006) else Color.White

    /**
     * The main action's fill (a PrimaryButton): the accent, or the foreground when the accent is a grey, as
     * monochrome themes' are (Vantablack's), where a grey pill would read as disabled. Text on it is [background].
     */
    val primary = if (maxOf(accent.red, accent.green, accent.blue) - minOf(accent.red, accent.green, accent.blue) < 0.08f) foreground else accent

    /** Separators and the hairline edges of cards. */
    val border = if (isLight) Color(0xFFE2E2E2) else Color(0xFF2A2A2A)

    /** Destructive actions and errors. */
    val red = if (isLight) Color(0xFFE01B24) else Color(0xFFFF7B63)
    val green = if (isLight) Color(0xFF26A269) else Color(0xFF2EC27E)

    /** The interface's text: Adwaita Sans. */
    val sans = TextStyle(fontFamily = GoogleSans, fontSize = TextSize.Body, color = foreground)

    /** Terminal output, code and widgets: Adwaita Mono. */
    val mono = TextStyle(fontFamily = AdwaitaMono, fontSize = TextSize.Body, color = foreground)
}

/**
 * Launcher colors, driven by the active Omarchy theme. Until one is applied
 * they're the defaults above, which match Tokyo Night.
 */
object Palette {
    var current by mutableStateOf(ThemePalette(emptyMap()))
        private set

    fun apply(theme: Map<String, String>) {
        current = ThemePalette(theme)
    }

    /** Puts back a palette taken from [current], after drawing in other colors for a while. */
    fun restore(palette: ThemePalette) {
        current = palette
    }

    fun named(name: String): Color? = current.named[name]

    /** Text drawn straight on Android's wallpaper (with no theme), as dark or light as the wallpaper asks; null with a theme. */
    var onWallpaper by mutableStateOf<Color?>(null)

    /** Home's clock and week, on the wallpaper: the theme's foreground, whose wallpapers it suits, or [onWallpaper]. */
    val wallpaperText get() = onWallpaper ?: foreground

    val isLight get() = current.isLight
    val background get() = current.background
    val surface get() = current.surface
    val popover get() = current.popover
    val overlay get() = current.overlay
    val foreground get() = current.foreground
    val muted get() = current.muted
    val accent get() = current.accent
    val onAccent get() = current.onAccent
    val primary get() = current.primary

    /** The accent tinted into the surface: selected or highlighted things and secondary buttons (../docs/DESIGN_SYSTEM.md). */
    val tonal get() = androidx.compose.ui.graphics.lerp(current.surface, current.accent, 0.22f)
    val border get() = current.border
    val red get() = current.red
    val green get() = current.green

    /** The translucent fill of tiles, bars and rails over the wallpaper. */
    val glass get() = background.copy(alpha = Style.GLASS.toFloat())
}

/**
 * How the launcher draws itself, independent of the theme's colors, read where it's drawn: the current
 * [Style] from style.toml, which StyleStore sets, then what ThemeStore keeps in preferences (home, the app
 * list, gestures).
 */
object LauncherStyle {
    var style by mutableStateOf(Style())

    /** App icons as silhouettes in the accent color rather than their own colors. */
    val monochromeIcons get() = style[Style.MONOCHROME_ICONS]

    /** Home screen apps as bare icons on the wallpaper instead of framed tiles. */
    val bareAppIcons get() = !style[Style.APP_TILES]

    /** The outline of tiles, the prompt bar and the rails. */
    val tileBorder: Color get() = color(style[Style.TILE_BORDER], Palette.border)

    /** The outline of the tile in use or being arranged. */
    val focusBorder: Color get() = color(style[Style.TILE_BORDER_FOCUSED], Palette.accent)

    /** How thick tiles' outlines are; 0 for none. [frame] draws any but the accent's as a hairline at most. */
    val borderWidth: Dp get() = style[Style.TILE_BORDER_WIDTH].toFloat().dp

    /** How thick full-screen panels' outlines are; 0 for none. */
    val panelBorderWidth: Dp get() = style[Style.SCREEN_BORDER_WIDTH].toFloat().dp

    /** How thick the focused tile's outline is: never so thin it can't be told apart. */
    val focusWidth: Dp get() = maxOf(borderWidth, 2.dp)

    /**
     * What widgets multiply their corner radius by (owl's `corners`): 1, as the launcher's frames are always
     * round (../docs/DESIGN_SYSTEM.md).
     */
    const val cornerScale = 1f

    /** [bar]'s band on home, or null without one. */
    fun barFill(bar: Style.Bar): Color? {
        if (!style[bar.framed]) return null
        return color(style[bar.background], Palette.background).copy(alpha = style[bar.opacity].toFloat())
    }

    /** How thick the line along [bar]'s band is; 0 for none. */
    fun barLineWidth(bar: Style.Bar): Dp = style[bar.borderWidth].toFloat().dp

    /** The line along [bar]'s band facing the tiles, or null for none. */
    fun barLine(bar: Style.Bar): Color? =
        when (val spec = style[bar.border]) {
            ColorSpec.NONE -> null
            ColorSpec.THEME -> tileBorder
            else -> color(spec, Palette.border)
        }

    /** A color setting's value: [theme] for "theme" or a color this theme lacks. */
    private fun color(
        spec: String,
        theme: Color,
    ): Color =
        when {
            spec == ColorSpec.THEME -> theme
            spec.startsWith("#") -> hexColor(spec) ?: theme
            else -> Palette.named(spec) ?: theme
        }

    /** What home shows above the bar. */
    var home by mutableStateOf(HomeLayout.Pages)

    /** The app list as names, with an A–Z index, instead of icons. */
    var textAppList by mutableStateOf(false)

    /** How many home pages there are; 0 grows them as tiles need room. */
    var pageCount by mutableIntStateOf(0)

    /** How much of home shows through the open app list, and how blurred the wallpaper is behind it. */
    var drawerTransparency by mutableStateOf(Transparency.None)
    var drawerBlur by mutableStateOf(Blur.Strong)

    /** How the large clock draws the time. */
    var clockStyle by mutableStateOf(ClockStyle.of(null))

    /** How much darker home draws the wallpaper, in percent, so what's on it reads better. */
    var wallpaperDim by mutableIntStateOf(0)

    /** Android's status bar over home; hidden, a swipe down from the top edge brings it back for a moment. */
    var statusBar by mutableStateOf(true)

    /** Searcho's card above the bar: the date, battery, music and quick toggles, swiped through. */
    var glanceCard by mutableStateOf(true)

    /**
     * What the minimal and search homes show (HomeHero): [HERO_TERMINAL], [HERO_CLOCK] or a widget's file name; and
     * whether it sits low, above the glance card, rather than high.
     */
    var hero by mutableStateOf(HERO_TERMINAL)
    var heroLow by mutableStateOf(false)

    /** Every glance card page, in the order settings put them; [glanceHidden] are off. */
    var glanceOrder by mutableStateOf(GlancePage.entries.toList())
    var glanceHidden by mutableStateOf(emptySet<GlancePage>())

    /** The glance card's pages that show, in order. */
    val glancePages get() = glanceOrder - glanceHidden

    /** The shortcuts on the bar while searching, as the glance card's pages: shown at all, their order, those off. */
    var shortcuts by mutableStateOf(true)
    var shortcutOrder by mutableStateOf(BarShortcut.entries.toList())
    var shortcutHidden by mutableStateOf(emptySet<BarShortcut>())
    val barShortcuts get() = if (shortcuts) shortcutOrder - shortcutHidden else emptyList()


    /** Where the bar sends what's typed: a search engine, in the default browser (Google unless picked); null for the agent. */
    var searchEngine by mutableStateOf<SearchEngine?>(SearchEngine.Google)

    /** The apps by the bar that search what's typed (packages, at most [MAX_IN_APP_SEARCH]); null for the first installed. */
    var inAppSearch by mutableStateOf<List<String>?>(null)

    /** The app list opens the app by itself once what's typed matches only that one. */
    var openSingleMatch by mutableStateOf(false)

    /** How much Pilot OS answers touches with haptics (settings › gestures). */
    var haptics by mutableStateOf(HapticLevel.Full)

    /** What a swipe down and a double tap on empty home do. */
    var swipeDown by mutableStateOf(Gesture.Notifications)

    /**
     * What a swipe up opens: the app list to browse, the keyboard down so more apps show ([Gesture.Apps]), or search
     * with the keyboard up to type ([Gesture.Search]). A tap on the bar always types.
     */
    var swipeUp by mutableStateOf(Gesture.Apps)
    var doubleTap by mutableStateOf(Gesture.None)
    var longPress by mutableStateOf(Gesture.Menu)

    /** The shape frames use: GNOME rounds everything, [radius] at the corners. */
    fun shape(radius: Dp = 12.dp): Shape = RoundedCornerShape(radius)
}

/** What the home screen shows above the bar. */
enum class HomeLayout(
    /** Saved in preferences: never rename. */
    val id: String,
    val label: String,
) {
    /** The clock over pages full of widgets and pinned apps: the home for making and using widgets. */
    Pages("pages", "pages"),

    /** The clock, what's playing and the apps opened most, by name; no widgets. */
    Minimal("minimal", "minimal"),

    /** Nothing but the bar: every app, contact and answer is a few letters away. */
    Bar("bar", "search"),
    ;

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: Pages
    }
}

/** How much of home shows through the open app list. */
enum class Transparency(
    /** Saved in preferences: never rename. */
    val id: String,
    val label: String,
    val alpha: Float,
) {
    None("none", "off", 1f),
    Low("low", "low", 0.82f),
    Medium("medium", "medium", 0.66f),
    High("high", "high", 0.5f),
    ;

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: None
    }
}

/** How blurred the wallpaper is behind the open app list. */
enum class Blur(
    /** Saved in preferences: never rename. */
    val id: String,
    val label: String,
    val radius: Dp,
) {
    Off("off", "off", 0.dp),
    Light("light", "light", 20.dp),
    Medium("medium", "medium", 40.dp),
    Strong("strong", "strong", 72.dp),
    ;

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: Strong
    }
}

/** A shortcut on the bar while searching (BarShortcuts); settings › home turns each on and orders them. */
enum class BarShortcut(
    /** Saved in preferences: never rename. */
    val id: String,
    val label: String,
    val icon: ImageVector,
) {
    Search("search", "search the web", Icons.Search),
    Agent("agent", "ask the agent", Icons.Agent),
    Commands("commands", "/ commands", Icons.Slash),
    Apps("apps", "search in apps", Icons.Apps),
    ;

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id }
    }
}

/** A web search engine the bar can search with, in the default browser. */
enum class SearchEngine(
    /** Saved in preferences: never rename. */
    val id: String,
    val label: String,
    val url: String,
    /** Its Android app, whose icon is its mark in the bar ([appMark]). */
    val app: String?,
) {
    Google("google", "Google", "https://www.google.com/search?q=", "com.google.android.googlequicksearchbox"),
    DuckDuckGo("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q=", "com.duckduckgo.mobile.android"),
    Brave("brave", "Brave Search", "https://search.brave.com/search?q=", "com.brave.browser"),
    Bing("bing", "Bing", "https://www.bing.com/search?q=", "com.microsoft.bing"),
    Startpage("startpage", "Startpage", "https://www.startpage.com/do/search?q=", null),
    Perplexity("perplexity", "Perplexity", "https://www.perplexity.ai/search?q=", "ai.perplexity.app.android"),
    ;

    companion object {
        /** Saved as the engine's id, or [AGENT] for the agent. */
        const val AGENT = "agent"

        fun of(id: String?) = entries.firstOrNull { it.id == id }
    }
}

/** How home's large clock draws the time. */
enum class ClockStyle(
    /** Saved in preferences: never rename. */
    val id: String,
    val label: String,
) {
    Light("light", "light"),
    Bold("bold", "bold"),
    Stacked("stacked", "stacked"),
    Analog("analog", "analog"),

    /** The hours and the minutes on two pills of round, heavy numerals, the hours' in the accent, the date on a chip under them. */
    Pills("pills", "pills"),

    /** The hours over the minutes in round, heavy numerals, the hours on an accent shape. */
    Rounded("rounded", "rounded"),
    ;

    companion object {
        /** Pills unless one was picked, so a pick (Light included) stays. */
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: Pills
    }
}

/** What a gesture on empty home space does. */
enum class Gesture(
    /** Saved in preferences: never rename. */
    val id: String,
    val label: String,
) {
    None("none", "nothing"),
    Notifications("notifications", "notifications"),
    Lock("lock", "lock screen"),
    Search("search", "search"),
    Apps("apps", "app list"),
    Settings("settings", "launcher settings"),

    /** A menu as stock launchers have on a long press: wallpaper and style, widgets, settings. */
    Menu("menu", "home menu"),
    ;

    companion object {
        fun of(
            id: String?,
            default: Gesture,
        ) = entries.firstOrNull { it.id == id } ?: default
    }
}

/**
 * A card, field or panel in GNOME's style: clipped and filled in [radius]. Only the accent draws a
 * full outline (focus, selection); any other [color] is a hairline edge, as libadwaita's cards have.
 */
fun Modifier.frame(
    width: Dp,
    color: Color,
    fill: Color = Color.Transparent,
    radius: Dp = 12.dp,
): Modifier {
    val shape = LauncherStyle.shape(radius)
    val stroke = if (color == Palette.accent) width else minOf(width, 1.dp)
    // 0.dp is Compose's hairline, which border() still draws.
    return clip(shape).background(fill, shape).then(if (stroke > 0.dp) Modifier.border(stroke, color, shape) else Modifier)
}

/**
 * Omarchy's gaps between framed surfaces, like Hyprland's gaps_in and gaps_out. [HomeGap] is between two of
 * home's tiles (the grid, the strip and the bar); [EdgeGap] is from them to the screen's safe edges; [PanelGap]
 * is from full-screen panels to those edges. The user's, from style.toml.
 */
val HomeGap: Dp get() = LauncherStyle.style[Style.GAPS_IN].toFloat().dp

/** See [HomeGap]. */
val EdgeGap: Dp get() = LauncherStyle.style[Style.GAPS_OUT].toFloat().dp

/** See [HomeGap]. */
val PanelGap: Dp get() = LauncherStyle.style[Style.SCREEN_GAPS_OUT].toFloat().dp

/** The widest a column of text and rows gets on a big screen: the bar beside landscape home, text-heavy panels. */
val ReadingWidth = 640.dp

/** A home-screen surface over the wallpaper: tiles, the prompt bar, the rails; outlined as focused while [focused]. */
fun Modifier.tile(focused: Boolean = false): Modifier =
    frame(
        if (focused) LauncherStyle.focusWidth else LauncherStyle.borderWidth,
        if (focused) LauncherStyle.focusBorder else LauncherStyle.tileBorder,
        Palette.glass,
    )

/**
 * The launcher's text style in the theme's foreground color: Adwaita Sans, as GNOME apps write.
 * (Named from before the launcher was GNOME's; [Code] is the monospace one.)
 */
val Mono get() = Palette.current.sans

/** Monospace text, for terminal output, commands and package names: Adwaita Mono. */
val Code get() = Palette.current.mono

/**
 * The launcher's text sizes. Nothing is smaller than [Small], which is still
 * readable on a phone at arm's length; Android's font size scales them all.
 */
object TextSize {
    /** Second lines, statuses, hints and labels under icons. */
    val Small = 12.sp

    /** Everything else; [Mono]'s size. */
    val Body = 14.sp

    /** List items and menu entries. */
    val Item = 15.sp

    /** Fields and dialog text. */
    val Large = 16.sp

    /** Screen and dialog titles. */
    val Title = 18.sp
}


/** Sentence case, for every title, button and label (../docs/DESIGN_SYSTEM.md): only the first letter, if it's lower case. */
fun sentenceCase(text: String): String = if (text.firstOrNull()?.isLowerCase() == true) text.replaceFirstChar { it.uppercase() } else text

/**
 * The few Nerd Font glyphs omarchy uses that Android lacks: weather (U+E300–E3E3, see
 * weatherIcon()) plus the launcher's own [Glyph]s. A subset of Symbols Nerd Font 3.5.1, made
 * with pyftsubset; Weather Icons by Erik Flowers, SIL OFL 1.1; Material Design Icons, Apache 2.0.
 */
val NerdSymbols = FontFamily(Font(R.font.nerd_symbols))

/** The Material Design Icons in [NerdSymbols] the launcher draws with [Symbol]. */
object Glyph {
    /** nf-md-check 󰄬 */
    const val Check = "\uDB80\uDD2C"

    /** nf-md-close 󰅖 */
    const val Close = "\uDB80\uDD56"

    /** nf-md-chevron_down 󰅀 */
    const val ChevronDown = "\uDB80\uDD40"

    /** nf-md-chevron_right 󰅂 */
    const val ChevronRight = "\uDB80\uDD42"

    /** nf-md-chevron_up 󰅃 */
    const val ChevronUp = "\uDB80\uDD43"
}

/** Status/navigation bar icons follow the theme's light or dark mode. */
fun applySystemBars(
    activity: androidx.activity.ComponentActivity,
    light: Boolean,
) {
    val transparent = android.graphics.Color.TRANSPARENT
    val style =
        if (light) {
            androidx.activity.SystemBarStyle.light(transparent, transparent)
        } else {
            androidx.activity.SystemBarStyle.dark(transparent)
        }
    activity.enableEdgeToEdge(style, style)
}

/** The minimal and search homes' terminal and clock, as [LauncherStyle.hero] names them; widgets go by file name. */
const val HERO_TERMINAL = "terminal"
const val HERO_CLOCK = "clock"

/**
 * How much the phone answers touches ([Haptics]): not at all; [Subtle], only when something happens (an app opens,
 * something is added, made or stopped, a tile is set down, a long press); or [Full], small steps too (a glance page,
 * a switch, the letters of the A–Z strip, a widget's own taps).
 */
enum class HapticLevel(
    /** Saved in preferences: never rename. */
    val id: String,
    val label: String,
) {
    Off("off", "off"),
    Subtle("subtle", "subtle"),
    Full("full", "full"),
    ;

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: Full
    }
}
