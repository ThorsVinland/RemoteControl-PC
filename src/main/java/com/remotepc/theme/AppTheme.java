package com.remotepc.theme;

import atlantafx.base.theme.PrimerDark;
import atlantafx.base.theme.PrimerLight;
import javafx.application.Application;
import javafx.scene.Parent;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class AppTheme {

    public record ColorPalette(
            String background,
            String surface,
            String surfaceVariant,
            String border,
            String text,
            String textSecondary,
            String power,
            String apps,
            String volume,
            String media,
            String server,
            String success,
            String error,
            String warning,
            String info
    ) {}

    public record ThemePreset(
            String id,
            String name,
            String description,
            ColorPalette dark,
            ColorPalette light
    ) {
        public ColorPalette palette(boolean isDark) {
            return isDark ? dark : light;
        }
    }

    private static final Map<String, ThemePreset> PRESETS = new LinkedHashMap<>();

    static {
        // Exact colors from RemoteControl-Mobile/src/theme/colors.ts & presets.ts
        register(new ThemePreset(
                "midnight_teal",
                "Midnight Teal",
                "Deep navy with teal accents (Mobile Default)",
                new ColorPalette(
                        "#0A0E12", "#131920", "#1C232C", "#252D38", "#E8EDF2", "#7C8A9A",
                        "#EF4B5F", "#14B8A6", "#3EA0DA", "#F0994D", "#7C6FE0",
                        "#14B8A6", "#EF4B5F", "#F0994D", "#3EA0DA"
                ),
                new ColorPalette(
                        "#F3F6F8", "#FFFFFF", "#E9EEF2", "#D8E0E6", "#0F1720", "#5A6B78",
                        "#DC2F45", "#0F9C8C", "#2381BC", "#D97C1F", "#6552CC",
                        "#0F9C8C", "#DC2F45", "#D97C1F", "#2381BC"
                )
        ));

        register(new ThemePreset(
                "deep_indigo",
                "Deep Indigo",
                "Calm dark blue-violet tones",
                new ColorPalette(
                        "#0F1117", "#181B24", "#22262F", "#2C303B", "#F0F1F5", "#9297A6",
                        "#E23744", "#6366F1", "#22C55E", "#F59E0B", "#A855F7",
                        "#22C55E", "#EF4444", "#F59E0B", "#38BDF8"
                ),
                new ColorPalette(
                        "#F6F7FB", "#FFFFFF", "#EDEFF6", "#DCDFE8", "#12141B", "#5C6270",
                        "#DC2626", "#4F46E5", "#16A34A", "#D97706", "#9333EA",
                        "#16A34A", "#DC2626", "#D97706", "#0284C7"
                )
        ));

        register(new ThemePreset(
                "graphite_cyan",
                "Graphite Cyan",
                "Sharp dark graphite with electric cyan",
                new ColorPalette(
                        "#0D0F12", "#16191E", "#1F232A", "#2A2F38", "#EDF0F3", "#8B93A0",
                        "#F2495C", "#00D4C8", "#5B8DEF", "#FFA53E", "#9D6FE0",
                        "#00D4C8", "#F2495C", "#FFA53E", "#5B8DEF"
                ),
                new ColorPalette(
                        "#F5F7F9", "#FFFFFF", "#EAEDF1", "#DBE0E6", "#10131A", "#586270",
                        "#DC2C40", "#009488", "#3A6FD8", "#DB841C", "#7A4FCF",
                        "#009488", "#DC2C40", "#DB841C", "#3A6FD8"
                )
        ));

        register(new ThemePreset(
                "warm_slate",
                "Warm Slate",
                "Warm neutral grays with amber accents",
                new ColorPalette(
                        "#141312", "#1D1B19", "#282521", "#332F29", "#F2EFEA", "#A39C8E",
                        "#D4453A", "#3D8FDB", "#5FA36B", "#DB8A2E", "#8A6FD1",
                        "#5FA36B", "#FF7A6E", "#F0AC5A", "#6FB3F0"
                ),
                new ColorPalette(
                        "#FAF8F5", "#FFFFFF", "#F0ECE5", "#E2DCD1", "#1E1B16", "#75695A",
                        "#C13B2F", "#2472B8", "#3F7D4B", "#B96F1E", "#6F55B5",
                        "#3F7D4B", "#C13B2F", "#B96F1E", "#2472B8"
                )
        ));

        register(new ThemePreset(
                "ember",
                "Ember",
                "Warm red-orange energetic palette",
                new ColorPalette(
                        "#141110", "#1E1917", "#2A2320", "#362D28", "#F5EEE9", "#A69488",
                        "#E5433A", "#E8823D", "#D9A441", "#E5433A", "#C2542E",
                        "#5FA36B", "#FF5E51", "#F0C56A", "#4F9BC7"
                ),
                new ColorPalette(
                        "#FBF7F4", "#FFFFFF", "#F3EBE4", "#E6D9CD", "#221A15", "#7A6A5C",
                        "#D1382F", "#D5731F", "#B8873A", "#D1382F", "#AC4526",
                        "#3F7D4B", "#D1382F", "#B8873A", "#2A7FA8"
                )
        ));

        register(new ThemePreset(
                "crimson",
                "Crimson",
                "Bold crimson accents",
                new ColorPalette(
                        "#120E0F", "#1C1517", "#281D20", "#35262A", "#F5EAEC", "#A38A8F",
                        "#E6293F", "#C43A4A", "#9C4550", "#D94438", "#7A3140",
                        "#4E9B63", "#FF4757", "#E0A542", "#5B8FBD"
                ),
                new ColorPalette(
                        "#FBF4F4", "#FFFFFF", "#F4E7E8", "#E8D3D5", "#241315", "#7D5D61",
                        "#D01E35", "#B23346", "#8A3E48", "#C93A2F", "#6E2C39",
                        "#3F8552", "#D01E35", "#C08A2E", "#3E76A8"
                )
        ));

        register(new ThemePreset(
                "original",
                "Classic",
                "Bold classic section colors",
                new ColorPalette(
                        "#121212", "#1E1E1E", "#2C2C2C", "#333333", "#FFFFFF", "#AAAAAA",
                        "#C62828", "#1565C0", "#2E7D32", "#E65100", "#4A148C",
                        "#4CAF50", "#F44336", "#FF9800", "#2196F3"
                ),
                new ColorPalette(
                        "#F5F5F5", "#FFFFFF", "#EEEEEE", "#DDDDDD", "#111111", "#555555",
                        "#D32F2F", "#1976D2", "#388E3C", "#F57C00", "#6A1B9A",
                        "#388E3C", "#D32F2F", "#F57C00", "#1976D2"
                )
        ));
    }

    private AppTheme() {}

    private static void register(ThemePreset preset) {
        PRESETS.put(preset.id(), preset);
    }

    public static List<ThemePreset> getPresets() {
        return List.copyOf(PRESETS.values());
    }

    public static ThemePreset getPreset(String id) {
        return PRESETS.getOrDefault(id, PRESETS.get("midnight_teal"));
    }

    public static ColorPalette apply(Parent root, String presetId, boolean darkMode) {
        Application.setUserAgentStylesheet(
                darkMode ? new PrimerDark().getUserAgentStylesheet()
                         : new PrimerLight().getUserAgentStylesheet()
        );

        ColorPalette p = getPreset(presetId).palette(darkMode);
        String accentText = isLightColor(p.apps()) ? "#0F1720" : "#FFFFFF";

        // Override AtlantaFX base tokens + custom tokens to match the Mobile App exactly
        String inlineVars = String.join(" ",
                "-pc-bg:", p.background(), ";",
                "-pc-surface:", p.surface(), ";",
                "-pc-surface-variant:", p.surfaceVariant(), ";",
                "-pc-border:", p.border(), ";",
                "-pc-text:", p.text(), ";",
                "-pc-text-secondary:", p.textSecondary(), ";",
                "-pc-power:", p.power(), ";",
                "-pc-apps:", p.apps(), ";",
                "-pc-accent-text:", accentText, ";",
                "-pc-volume:", p.volume(), ";",
                "-pc-media:", p.media(), ";",
                "-pc-server:", p.server(), ";",
                "-pc-success:", p.success(), ";",
                "-pc-error:", p.error(), ";",
                "-pc-warning:", p.warning(), ";",
                "-pc-info:", p.info(), ";",
                "-color-bg-default:", p.background(), ";",
                "-color-bg-subtle:", p.surface(), ";",
                "-color-bg-inset:", p.surfaceVariant(), ";",
                "-color-border-default:", p.border(), ";",
                "-color-border-muted:", p.border(), ";",
                "-color-fg-default:", p.text(), ";",
                "-color-fg-muted:", p.textSecondary(), ";",
                "-color-accent-emphasis:", p.apps(), ";",
                "-color-accent-fg:", p.apps(), ";",
                "-color-success-emphasis:", p.success(), ";",
                "-color-success-fg:", p.success(), ";",
                "-color-danger-emphasis:", p.error(), ";",
                "-color-danger-fg:", p.error(), ";"
        );

        root.setStyle(inlineVars);
        return p;
    }

    public static String toRgba(String hex, double alpha) {
        String clean = hex.replace("#", "");
        int r = Integer.parseInt(clean.substring(0, 2), 16);
        int g = Integer.parseInt(clean.substring(2, 4), 16);
        int b = Integer.parseInt(clean.substring(4, 6), 16);
        return String.format(java.util.Locale.US, "rgba(%d, %d, %d, %.2f)", r, g, b, alpha);
    }

    public static boolean isLightColor(String hex) {
        String clean = hex.replace("#", "");
        int r = Integer.parseInt(clean.substring(0, 2), 16);
        int g = Integer.parseInt(clean.substring(2, 4), 16);
        int b = Integer.parseInt(clean.substring(4, 6), 16);
        double luminance = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
        return luminance > 0.62;
    }
}
