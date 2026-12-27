package com.eterna.literec.mc12111.theme;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Standalone theme, color customization, and laptop eco-optimization settings.
 * Stored in config/literec/theme.json so com.eterna.literec.core.config.LiteRecConfig
 * and existing config/literec/config.json remain 100% untouched and compatible.
 */
public final class LiteRecThemeConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public static final int[] AUDIO_CACHE_PRESETS_MB = {8, 16, 32, 64};

    public enum ColorTarget {
        ACCENT("Акцент", "Accent"),
        PANEL_BG("Фон меню", "Panel BG"),
        BORDER("Рамка", "Border"),
        TEXT("Текст", "Text"),
        HUD_BG("Фон HUD", "HUD BG"),
        HUD_REC("REC", "REC"),
        HUD_PAUSE("Пауза", "Pause"),
        HUD_SAVING("Сохранение", "Saving");

        public final String ruLabel;
        public final String enLabel;

        ColorTarget(String ruLabel, String enLabel) {
            this.ruLabel = ruLabel;
            this.enLabel = enLabel;
        }
    }

    public static final class ThemePreset {
        public final String id;
        public final String ruName;
        public final String enName;
        public final int panelBgRgb;
        public final int panelHoverRgb;
        public final int borderRgb;
        public final int borderHoverRgb;
        public final int infoBgRgb;
        public final int tabActiveRgb;
        public final int tabInactiveRgb;
        public final int btnBgRgb;
        public final int btnHoverRgb;
        public final int accentRgb;
        public final int textPrimaryRgb;
        public final int textMutedRgb;
        public final int hudBgRgb;
        public final int hudBorderRgb;
        public final int hudRecRgb;
        public final int hudPauseRgb;
        public final int hudSavingRgb;

        ThemePreset(
                String id, String ruName, String enName,
                int panelBgRgb, int panelHoverRgb, int borderRgb, int borderHoverRgb,
                int infoBgRgb, int tabActiveRgb, int tabInactiveRgb,
                int btnBgRgb, int btnHoverRgb,
                int accentRgb, int textPrimaryRgb, int textMutedRgb,
                int hudBgRgb, int hudBorderRgb,
                int hudRecRgb, int hudPauseRgb, int hudSavingRgb
        ) {
            this.id = id;
            this.ruName = ruName;
            this.enName = enName;
            this.panelBgRgb = panelBgRgb;
            this.panelHoverRgb = panelHoverRgb;
            this.borderRgb = borderRgb;
            this.borderHoverRgb = borderHoverRgb;
            this.infoBgRgb = infoBgRgb;
            this.tabActiveRgb = tabActiveRgb;
            this.tabInactiveRgb = tabInactiveRgb;
            this.btnBgRgb = btnBgRgb;
            this.btnHoverRgb = btnHoverRgb;
            this.accentRgb = accentRgb;
            this.textPrimaryRgb = textPrimaryRgb;
            this.textMutedRgb = textMutedRgb;
            this.hudBgRgb = hudBgRgb;
            this.hudBorderRgb = hudBorderRgb;
            this.hudRecRgb = hudRecRgb;
            this.hudPauseRgb = hudPauseRgb;
            this.hudSavingRgb = hudSavingRgb;
        }
    }

    public static final ThemePreset[] PRESETS = {
            new ThemePreset("obsidian", "Обсидиан", "Obsidian",
                    0x151519, 0x1F1F26, 0x26262F, 0x3E3E4C, 0x121216,
                    0x24242C, 0x141418, 0x1C1C22, 0x26262E,
                    0x4ADE80, 0xFFFFFF, 0x8A8A96,
                    0x141418, 0x282832, 0xEF4444, 0xF59E0B, 0x4ADE80),
            new ThemePreset("crimson", "Рубин", "Crimson",
                    0x171214, 0x24191D, 0x332229, 0x5C2C38, 0x120E10,
                    0x2E1A21, 0x141012, 0x21161B, 0x311F27,
                    0xF43F5E, 0xFFF1F2, 0xA88A93,
                    0x161013, 0x3D212B, 0xFB7185, 0xFBBF24, 0x4ADE80),
            new ThemePreset("emerald", "Изумруд", "Emerald",
                    0x101714, 0x18241F, 0x21362D, 0x34614D, 0x0C1210,
                    0x193126, 0x0F1513, 0x15221C, 0x1E332A,
                    0x10B981, 0xECFDF5, 0x84A396,
                    0x0E1512, 0x254034, 0xF87171, 0xFBBF24, 0x34D399),
            new ThemePreset("cyan", "Циан", "Cyber Cyan",
                    0x0F161A, 0x162228, 0x1F3640, 0x2F5E70, 0x0B1114,
                    0x162F3A, 0x0E1418, 0x142128, 0x1C313B,
                    0x22D3EE, 0xECFEFF, 0x7FA1AD,
                    0x0D1418, 0x22414F, 0xFB7185, 0xFBBF24, 0x22D3EE),
            new ThemePreset("amethyst", "Аметист", "Amethyst",
                    0x15121B, 0x201B2B, 0x302642, 0x523E75, 0x100E15,
                    0x2A203B, 0x14111A, 0x1D1826, 0x2B2239,
                    0xA78BFA, 0xF5F3FF, 0x9B90B0,
                    0x131019, 0x362B4A, 0xFB7185, 0xFBBF24, 0x34D399),
            new ThemePreset("sunset", "Закат", "Sunset",
                    0x191410, 0x261E17, 0x3B2C1F, 0x694A2F, 0x130F0C,
                    0x332418, 0x16120E, 0x221A14, 0x33261C,
                    0xF59E0B, 0xFFFBEB, 0xAD9880,
                    0x16110D, 0x453221, 0xEF4444, 0xFCD34D, 0x4ADE80),
            new ThemePreset("midnight", "Полночь", "Midnight",
                    0x0E131D, 0x161E2E, 0x212D44, 0x374E78, 0x0A0E16,
                    0x1A2840, 0x0D121B, 0x131B2A, 0x1D2940,
                    0x60A5FA, 0xEFF6FF, 0x8599B8,
                    0x0C111A, 0x24344F, 0xF87171, 0xFBBF24, 0x34D399),
            new ThemePreset("slate", "Светлая", "Frost Slate",
                    0xE8ECF1, 0xDCE3EC, 0xC4CDD9, 0x8C9BAE, 0xDFE5EC,
                    0xCFD8E3, 0xE2E7EE, 0xD7DFE8, 0xC8D3E0,
                    0x2563EB, 0x0F172A, 0x475569,
                    0xECEFF4, 0xB8C3D1, 0xDC2626, 0xD97706, 0x059669)
    };

    // Persisted theme fields
    public String themePreset = "obsidian";
    public int panelBgRgb = 0x151519;
    public int panelHoverRgb = 0x1F1F26;
    public int borderRgb = 0x26262F;
    public int borderHoverRgb = 0x3E3E4C;
    public int infoBgRgb = 0x121216;
    public int tabActiveRgb = 0x24242C;
    public int tabInactiveRgb = 0x141418;
    public int btnBgRgb = 0x1C1C22;
    public int btnHoverRgb = 0x26262E;
    public int accentRgb = 0x4ADE80;
    public int textPrimaryRgb = 0xFFFFFF;
    public int textMutedRgb = 0x8A8A96;
    public int hudBgRgb = 0x141418;
    public int hudBorderRgb = 0x282832;
    public int hudRecRgb = 0xEF4444;
    public int hudPauseRgb = 0xF59E0B;
    public int hudSavingRgb = 0x4ADE80;
    public int hudOpacityPercent = 93;
    public int menuOpacityPercent = 98;

    // Extra laptop optimization settings (kept in theme.json to avoid modifying core config)
    public boolean ecoPowerMode = true;
    public boolean zeroIdleAudioCache = false;
    public int maxAudioCacheMb = 16;
    public boolean reducedMenuFx = false;
    public boolean autoReleaseGpuOnStop = true;

    // Transient precomputed packed ARGB colors (zero bit shifts per frame)
    public transient int argbPanelBg;
    public transient int argbPanelHover;
    public transient int argbBorder;
    public transient int argbBorderHover;
    public transient int argbInfoBg;
    public transient int argbTabActive;
    public transient int argbTabInactive;
    public transient int argbBtnBg;
    public transient int argbBtnHover;
    public transient int argbAccent;
    public transient int argbTextPrimary;
    public transient int argbTextMuted;
    public transient int argbTextSubtle;
    public transient int argbHudBg;
    public transient int argbHudBorder;
    public transient int argbHudBorderHover;
    public transient int argbHudRec;
    public transient int argbHudRecDim;
    public transient int argbHudPause;
    public transient int argbHudSaving;
    public transient int argbScreenGradTop;
    public transient int argbScreenGradBot;
    public transient boolean isLightSurface;
    private transient boolean dirty = false;

    public LiteRecThemeConfig() {
        recomputePacked();
    }

    public void recomputePacked() {
        int menuA = clampAlpha(menuOpacityPercent);
        int hudA = clampAlpha(hudOpacityPercent);
        argbPanelBg = withAlpha(panelBgRgb, menuA);
        argbPanelHover = withAlpha(panelHoverRgb, menuA);
        argbBorder = withAlpha(borderRgb, 0xFF);
        argbBorderHover = withAlpha(borderHoverRgb, 0xFF);
        argbInfoBg = withAlpha(infoBgRgb, menuA);
        argbTabActive = withAlpha(tabActiveRgb, menuA);
        argbTabInactive = withAlpha(tabInactiveRgb, menuA);
        argbBtnBg = withAlpha(btnBgRgb, menuA);
        argbBtnHover = withAlpha(btnHoverRgb, menuA);
        argbAccent = withAlpha(accentRgb, 0xFF);
        argbTextPrimary = withAlpha(textPrimaryRgb, 0xFF);
        argbTextMuted = withAlpha(textMutedRgb, 0xFF);
        argbTextSubtle = withAlpha(mixRgb(textMutedRgb, panelBgRgb, 0.25f), 0xFF);
        argbHudBg = withAlpha(hudBgRgb, hudA);
        argbHudBorder = withAlpha(hudBorderRgb, Math.min(0xFF, hudA + 20));
        argbHudBorderHover = withAlpha(mixRgb(hudBorderRgb, accentRgb, 0.45f), 0xFF);
        argbHudRec = withAlpha(hudRecRgb, 0xFF);
        argbHudRecDim = withAlpha(hudRecRgb, 0x55);
        argbHudPause = withAlpha(hudPauseRgb, 0xFF);
        argbHudSaving = withAlpha(hudSavingRgb, 0xFF);

        isLightSurface = luminance(panelBgRgb) > 0.55f;
        if (isLightSurface) {
            argbScreenGradTop = 0xCC1E293B;
            argbScreenGradBot = 0xD80F172A;
        } else {
            int darkBase = shiftBrightness(panelBgRgb, -0.05f);
            argbScreenGradTop = withAlpha(darkBase, 0xDC);
            argbScreenGradBot = withAlpha(shiftBrightness(darkBase, 0.02f), 0xE8);
        }
    }

    public void applyPreset(String id) {
        ThemePreset p = findPreset(id);
        this.themePreset = p.id;
        this.panelBgRgb = p.panelBgRgb;
        this.panelHoverRgb = p.panelHoverRgb;
        this.borderRgb = p.borderRgb;
        this.borderHoverRgb = p.borderHoverRgb;
        this.infoBgRgb = p.infoBgRgb;
        this.tabActiveRgb = p.tabActiveRgb;
        this.tabInactiveRgb = p.tabInactiveRgb;
        this.btnBgRgb = p.btnBgRgb;
        this.btnHoverRgb = p.btnHoverRgb;
        this.accentRgb = p.accentRgb;
        this.textPrimaryRgb = p.textPrimaryRgb;
        this.textMutedRgb = p.textMutedRgb;
        this.hudBgRgb = p.hudBgRgb;
        this.hudBorderRgb = p.hudBorderRgb;
        this.hudRecRgb = p.hudRecRgb;
        this.hudPauseRgb = p.hudPauseRgb;
        this.hudSavingRgb = p.hudSavingRgb;
        this.dirty = true;
        recomputePacked();
    }

    public void resetColors() {
        this.hudOpacityPercent = 93;
        this.menuOpacityPercent = 98;
        applyPreset("obsidian");
    }

    public int getColor(ColorTarget target) {
        switch (target) {
            case ACCENT: return accentRgb;
            case PANEL_BG: return panelBgRgb;
            case BORDER: return borderRgb;
            case TEXT: return textPrimaryRgb;
            case HUD_BG: return hudBgRgb;
            case HUD_REC: return hudRecRgb;
            case HUD_PAUSE: return hudPauseRgb;
            case HUD_SAVING: return hudSavingRgb;
            default: return accentRgb;
        }
    }

    public void setColor(ColorTarget target, int rgb) {
        int clean = rgb & 0x00FFFFFF;
        this.themePreset = "custom";
        switch (target) {
            case ACCENT:
                accentRgb = clean;
                borderHoverRgb = mixRgb(borderRgb, clean, 0.45f);
                break;
            case PANEL_BG: {
                panelBgRgb = clean;
                boolean light = luminance(clean) > 0.55f;
                float dir = light ? -0.06f : 0.05f;
                panelHoverRgb = shiftBrightness(clean, dir);
                infoBgRgb = shiftBrightness(clean, light ? -0.03f : -0.02f);
                tabActiveRgb = shiftBrightness(clean, light ? -0.10f : 0.07f);
                tabInactiveRgb = shiftBrightness(clean, light ? -0.02f : -0.01f);
                btnBgRgb = shiftBrightness(clean, light ? -0.05f : 0.04f);
                btnHoverRgb = shiftBrightness(clean, light ? -0.11f : 0.09f);
                break;
            }
            case BORDER:
                borderRgb = clean;
                borderHoverRgb = mixRgb(clean, accentRgb, 0.45f);
                hudBorderRgb = clean;
                break;
            case TEXT:
                textPrimaryRgb = clean;
                textMutedRgb = mixRgb(clean, panelBgRgb, 0.42f);
                break;
            case HUD_BG: hudBgRgb = clean; break;
            case HUD_REC: hudRecRgb = clean; break;
            case HUD_PAUSE: hudPauseRgb = clean; break;
            case HUD_SAVING: hudSavingRgb = clean; break;
            default: break;
        }
        this.dirty = true;
        recomputePacked();
    }

    public void cycleAudioCachePreset() {
        for (int i = 0; i < AUDIO_CACHE_PRESETS_MB.length; i++) {
            if (maxAudioCacheMb <= AUDIO_CACHE_PRESETS_MB[i]) {
                maxAudioCacheMb = AUDIO_CACHE_PRESETS_MB[(i + 1) % AUDIO_CACHE_PRESETS_MB.length];
                dirty = true;
                return;
            }
        }
        maxAudioCacheMb = 16;
        dirty = true;
    }

    public void markDirty() {
        this.dirty = true;
    }

    public boolean isDirty() {
        return dirty;
    }

    public static ThemePreset findPreset(String id) {
        if (id != null) {
            for (ThemePreset p : PRESETS) {
                if (p.id.equalsIgnoreCase(id)) return p;
            }
        }
        return PRESETS[0];
    }

    public LiteRecThemeConfig sanitize() {
        if (themePreset == null || themePreset.isEmpty()) themePreset = "obsidian";
        panelBgRgb &= 0xFFFFFF;
        panelHoverRgb &= 0xFFFFFF;
        borderRgb &= 0xFFFFFF;
        borderHoverRgb &= 0xFFFFFF;
        infoBgRgb &= 0xFFFFFF;
        tabActiveRgb &= 0xFFFFFF;
        tabInactiveRgb &= 0xFFFFFF;
        btnBgRgb &= 0xFFFFFF;
        btnHoverRgb &= 0xFFFFFF;
        accentRgb &= 0xFFFFFF;
        textPrimaryRgb &= 0xFFFFFF;
        textMutedRgb &= 0xFFFFFF;
        hudBgRgb &= 0xFFFFFF;
        hudBorderRgb &= 0xFFFFFF;
        hudRecRgb &= 0xFFFFFF;
        hudPauseRgb &= 0xFFFFFF;
        hudSavingRgb &= 0xFFFFFF;
        hudOpacityPercent = Math.max(35, Math.min(100, hudOpacityPercent));
        menuOpacityPercent = Math.max(60, Math.min(100, menuOpacityPercent));
        maxAudioCacheMb = Math.max(4, Math.min(128, maxAudioCacheMb));
        recomputePacked();
        return this;
    }

    public static LiteRecThemeConfig load(Path configPath) {
        if (configPath != null && Files.exists(configPath)) {
            try (Reader reader = Files.newBufferedReader(configPath, StandardCharsets.UTF_8)) {
                LiteRecThemeConfig loaded = GSON.fromJson(reader, LiteRecThemeConfig.class);
                if (loaded != null) {
                    return loaded.sanitize();
                }
            } catch (Exception ignored) {
            }
        }
        return new LiteRecThemeConfig().sanitize();
    }

    public void save(Path configPath) {
        if (configPath == null) return;
        try {
            Path parent = configPath.getParent();
            if (parent != null) Files.createDirectories(parent);
            try (Writer writer = Files.newBufferedWriter(configPath, StandardCharsets.UTF_8)) {
                GSON.toJson(this, writer);
            }
            dirty = false;
        } catch (IOException ignored) {
        }
    }

    public void saveIfDirty(Path configPath) {
        if (dirty) save(configPath);
    }

    public static int withAlpha(int rgb, int alpha0to255) {
        return ((Math.max(0, Math.min(255, alpha0to255)) & 0xFF) << 24) | (rgb & 0x00FFFFFF);
    }

    public static int clampAlpha(int percent) {
        return Math.round(Math.max(0, Math.min(100, percent)) * 2.55f);
    }

    public static String formatHex(int rgb) {
        return String.format("#%06X", rgb & 0x00FFFFFF);
    }

    public static int parseHexRgb(String input, int fallback) {
        if (input == null) return fallback;
        String s = input.trim();
        if (s.startsWith("#")) s = s.substring(1);
        if (s.length() == 3) {
            char r = s.charAt(0), g = s.charAt(1), b = s.charAt(2);
            s = "" + r + r + g + g + b + b;
        }
        if (s.length() != 6) return fallback;
        try {
            return Integer.parseInt(s, 16) & 0x00FFFFFF;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public static float[] rgbToHsv(int rgb) {
        float r = ((rgb >> 16) & 0xFF) / 255.0f;
        float g = ((rgb >> 8) & 0xFF) / 255.0f;
        float b = (rgb & 0xFF) / 255.0f;
        float max = Math.max(r, Math.max(g, b));
        float min = Math.min(r, Math.min(g, b));
        float d = max - min;
        float h = 0.0f;
        if (d > 1e-5f) {
            if (max == r) h = ((g - b) / d) % 6.0f;
            else if (max == g) h = ((b - r) / d) + 2.0f;
            else h = ((r - g) / d) + 4.0f;
            h /= 6.0f;
            if (h < 0.0f) h += 1.0f;
        }
        float s = max <= 1e-5f ? 0.0f : d / max;
        return new float[]{h, s, max};
    }

    public static int hsvToRgb(float h, float s, float v) {
        float hh = h - (float) Math.floor(h);
        float ss = Math.max(0.0f, Math.min(1.0f, s));
        float vv = Math.max(0.0f, Math.min(1.0f, v));
        int sector = (int) Math.floor(hh * 6.0f);
        float f = hh * 6.0f - sector;
        float p = vv * (1.0f - ss);
        float q = vv * (1.0f - f * ss);
        float t = vv * (1.0f - (1.0f - f) * ss);
        float r, g, b;
        switch (sector % 6) {
            case 0: r = vv; g = t; b = p; break;
            case 1: r = q; g = vv; b = p; break;
            case 2: r = p; g = vv; b = t; break;
            case 3: r = p; g = q; b = vv; break;
            case 4: r = t; g = p; b = vv; break;
            default: r = vv; g = p; b = q; break;
        }
        int ri = Math.round(r * 255.0f);
        int gi = Math.round(g * 255.0f);
        int bi = Math.round(b * 255.0f);
        return ((ri & 0xFF) << 16) | ((gi & 0xFF) << 8) | (bi & 0xFF);
    }

    public static int mixRgb(int c1, int c2, float t) {
        float k = Math.max(0.0f, Math.min(1.0f, t));
        int r1 = (c1 >> 16) & 0xFF, g1 = (c1 >> 8) & 0xFF, b1 = c1 & 0xFF;
        int r2 = (c2 >> 16) & 0xFF, g2 = (c2 >> 8) & 0xFF, b2 = c2 & 0xFF;
        int r = Math.round(r1 + (r2 - r1) * k);
        int g = Math.round(g1 + (g2 - g1) * k);
        int b = Math.round(b1 + (b2 - b1) * k);
        return (r << 16) | (g << 8) | b;
    }

    public static int shiftBrightness(int rgb, float delta) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        int shift = Math.round(delta * 255.0f);
        r = Math.max(0, Math.min(255, r + shift));
        g = Math.max(0, Math.min(255, g + shift));
        b = Math.max(0, Math.min(255, b + shift));
        return (r << 16) | (g << 8) | b;
    }

    public static float luminance(int rgb) {
        float r = ((rgb >> 16) & 0xFF) / 255.0f;
        float g = ((rgb >> 8) & 0xFF) / 255.0f;
        float b = (rgb & 0xFF) / 255.0f;
        return 0.2126f * r + 0.7152f * g + 0.0722f * b;
    }
}
