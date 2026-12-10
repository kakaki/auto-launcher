package pl.kakaki.autolauncher;

/** Motywy graficzne launchera: tło (gradient albo tapeta systemowa) i kolor akcentu. */
final class Themes {
    static final class Theme {
        final int name; // R.string
        final int[] bg;     // null = tapeta systemowa
        final int accent;

        Theme(int name, int[] bg, int accent) {
            this.name = name;
            this.bg = bg;
            this.accent = accent;
        }
    }

    static final Theme[] ALL = {
            new Theme(R.string.theme_night, new int[]{0xFF0F1D31, 0xFF0A0F1A, 0xFF1C1030}, 0xFF1E7D4F),
            new Theme(R.string.theme_graphite, new int[]{0xFF2A2D33, 0xFF16171A, 0xFF22252B}, 0xFF3D7BD9),
            new Theme(R.string.theme_ocean, new int[]{0xFF0B3A4F, 0xFF061A24, 0xFF0A2E45}, 0xFF0097A7),
            new Theme(R.string.theme_sunset, new int[]{0xFF4A1F33, 0xFF1A0F1A, 0xFF5A2A16}, 0xFFE0673A),
            new Theme(R.string.theme_forest, new int[]{0xFF163322, 0xFF0A140F, 0xFF22381F}, 0xFF43A047),
            new Theme(R.string.theme_violet, new int[]{0xFF2B1650, 0xFF120A24, 0xFF3B1450}, 0xFF8E5CF7),
            new Theme(R.string.theme_oled, new int[]{0xFF000000, 0xFF000000, 0xFF000000}, 0xFF1E7D4F),
            new Theme(R.string.theme_wallpaper, null, 0xFF1E7D4F),
    };

    static Theme get(int i) {
        return ALL[i >= 0 && i < ALL.length ? i : 0];
    }

    private Themes() {
    }
}
