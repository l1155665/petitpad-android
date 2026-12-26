package com.petitpad.gamepad;

/** Finds the phone and supported app icons in the measured tablet layout. */
final class TabletMapScreen {
    enum View { WORLD, PHONE, MAP }

    static final class Target extends VaultPrompt.Match {
        final View view;
        final boolean appIcon;

        Target(View view, int x, int y, boolean appIcon) {
            super(x / 2560f, y / 1600f);
            this.view = view;
            this.appIcon = appIcon;
        }
    }

    private static final int[][] HUD_PHONE = {
        {-34,-45,0xfff2ca}, {-24,-38,0xecac55}, {0,-44,0xab7342}, {-33,0,0xfbeec7},
        {-22,-13,0xab7947}, {0,-16,0xaf7b51}, {-12,9,0xeece80}, {15,11,0xf9df8d},
        {-28,23,0xb17e4b}, {0,30,0x95c8b1}, {-18,34,0xb27d4f}, {24,41,0xab7443},
        {-32,45,0xfff2ca}, {0,47,0xb68856}, {28,45,0xfff2cb}
    };
    // Festival / event-season top bar (measured on TB321FU 2026-12-25): the
    // round phone button shows the player avatar inside a cream frame instead
    // of the original icon. Only the stable frame, corners and shadow are
    // sampled; inner colours are kept loose via wide offsets.
    private static final int[][] HUD_PHONE_FESTIVAL = {
        {-34,-45,0xfff2ca}, {-34,-30,0xfff1ca}, {-34,-15,0xfff3cd}, {-34,0,0xfff3cd},
        {-34,15,0xfff3cd}, {-34,30,0xfff1ca}, {-34,45,0xfff2ca},
        {-20,-49,0xfff2cb}, {25,-49,0xfff2cb}, {-20,48,0xfff2cb}, {20,48,0xfff2cb},
        {36,45,0xfff1ca}, {36,-30,0xc59d70}, {36,0,0xc59d70}, {36,30,0xc49e70},
        {36,15,0xc59d70}
    };
    private static final int[][] PHONE_CLOSE = {
        {-20,-20,0xfffad8}, {20,-19,0xfffad8}, {0,-2,0xfffad8}, {-7,15,0xfffad8},
        {19,12,0xfffad8}, {-30,28,0x42403d}, {0,29,0x42403d}, {37,25,0x42403d}
    };
    private static final int[][] PHONE_FOOTER = {
        {340,1405,0x42403d}, {447,1440,0x42403d}, {650,1415,0x42403d},
        {979,1410,0x42403d}, {1108,1400,0x43413e}, {284,1190,0xecead4}
    };
    private static final int[][] MAP_ICON = {
        {-63,-39,0xbbb370}, {-45,-62,0xbbb371}, {0,-67,0xbbb371}, {48,-48,0xbbb371},
        {64,-17,0xbab270}, {66,18,0xbbb371}, {-64,28,0xb7af6c}, {7,65,0xbbb371},
        {-48,-25,0xf2f2be}, {-42,10,0xe5cf56}, {-9,-40,0xbdbb5c}, {-10,-17,0xa59e4e},
        {2,0,0xe4d75e}, {32,-24,0xf3f3be}, {34,17,0xefedb5}, {4,34,0xe7d254},
        {-16,6,0xe5d255}, {20,23,0xf1f1c0}
    };
    private static final int[][] MAP_CONTROLS = {
        {2427,91,0xfffad8}, {2438,84,0xfffad8}, {2414,81,0xfffad8}, {2418,101,0xfffad8},
        {2439,106,0xfffad8}, {2395,120,0x352e2a}, {2452,130,0x352e2a},
        {130,970,0x352e2a}, {115,980,0xfffad9}, {110,949,0x352e2a}
    };

    private static final int[][] MEMO_ICON = {
        {-64,-23,0xdfb575}, {-9,-67,0xdfb575}, {-62,20,0xdfb575}, {67,19,0xdfb575},
        {-21,65,0xdfb575}, {0,61,0xd8b075}, {-26,-34,0xede25c}, {-12,-18,0xf2ecc2},
        {-24,6,0xf2e9be}, {13,22,0xe3b771}, {26,31,0xaa8e4b}, {-23,45,0xc08857},
        {4,40,0xfaf4c2}, {39,-10,0xaa774a}, {15,-19,0xf2ecc2}, {-10,0,0xeddb9f}
    };
    private static final int[][] GUIDE_ICON = {
        {-64,-23,0xcdbb74}, {-9,-67,0xcdbb74}, {-62,20,0xcdbb74}, {67,19,0xcdbb74},
        {-21,65,0xcdbc74}, {0,61,0xac8a31}, {-26,-34,0xeec432}, {-12,-18,0xfee565},
        {-24,6,0xecc231}, {13,22,0xc5900c}, {26,31,0xecc232}, {-23,45,0xecc230},
        {4,40,0xcf9c14}, {39,-10,0xfed75e}, {15,-19,0x94781b}, {-10,0,0xc59d24}
    };

    static boolean supports(String action) {
        return "map".equals(action) || "memo".equals(action) || "guidebook".equals(action);
    }

    static Target find(String action, int width, int height, VaultPrompt.Pixels pixels) {
        if (!GameHud.usesTabletLayout(width, height)) return null;
        float sx = width / 2560f, sy = height / 1600f;
        VaultPrompt.Pixels scaled = (x, y) -> pixels.rgbAt(Math.round(x * sx), Math.round(y * sy));
        if (score(scaled, 0, 0, MAP_CONTROLS, 23) >= 9) return new Target(View.MAP, 2427, 91, false);
        if (score(scaled, 157, 220, PHONE_CLOSE, 24) >= 7
                && score(scaled, 0, 0, PHONE_FOOTER, 26) >= 5) {
            int[][] icon = MAP_ICON;
            int column = 399;
            if ("memo".equals(action)) { icon = MEMO_ICON; column = 826; }
            if ("guidebook".equals(action)) { icon = GUIDE_ICON; column = 612; }
            int best = icon.length - 3, appX = 0, appY = 0;
            // Each app has a fixed column, but the row moves when the phone scrolls.
            for (int y = 430; y <= 1190; y += 3) {
                for (int x = column - 12; x <= column + 12; x += 3) {
                    int score = score(scaled, x, y, icon, 21);
                    if (score > best) { best = score; appX = x; appY = y; }
                }
            }
            return appY == 0 ? new Target(View.PHONE, 157, 220, false)
                    : new Target(View.PHONE, appX, appY, true);
        }
        if (score(scaled, 125, 93, HUD_PHONE, 26) >= 12
                || score(scaled, 125, 93, HUD_PHONE_FESTIVAL, 26) >= 12)
            return new Target(View.WORLD, 125, 93, false);
        return null;
    }

    private static int score(VaultPrompt.Pixels pixels, int x, int y, int[][] points, int tolerance) {
        int count = 0;
        for (int[] point : points) {
            int color = point[2], pixel = pixels.rgbAt(x + point[0], y + point[1]);
            if (Math.abs((pixel >> 16 & 255) - (color >> 16 & 255)) <= tolerance
                    && Math.abs((pixel >> 8 & 255) - (color >> 8 & 255)) <= tolerance
                    && Math.abs((pixel & 255) - (color & 255)) <= tolerance) count++;
        }
        return count;
    }
}
