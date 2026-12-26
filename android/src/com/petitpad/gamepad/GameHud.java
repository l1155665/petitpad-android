package com.petitpad.gamepad;

/** Coordinates checked against the 16:10 landscape game HUD. */
final class GameHud {
    static boolean usesTabletLayout(int width, int height) {
        return height > 0 && width >= height * 1.55f && width <= height * 1.65f;
    }

    static float movementX(boolean tablet) { return tablet ? 0.206f : 0.145f; }

    static float movementY(boolean tablet) { return tablet ? 0.749f : 0.78f; }

    static float movementRadius(boolean tablet) { return tablet ? 0.080f : 0.065f; }

    static boolean supportsAction(String id, boolean tablet) {
        // Context-dependent actions use a verified HUD target in GameTouchController.
        return !tablet || (!"vault".equals(id) && !"interact".equals(id) && !TabletMapScreen.supports(id));
    }

    /** Tablet actions owned by the dialogue chooser while an NPC choice list is on screen. */
    static boolean dialogNavigationAction(String id) {
        return "interact".equals(id) || "meal".equals(id) || "map".equals(id);
    }

    static float actionX(PadState.ActionSpec action, boolean tablet) {
        if (!tablet) return action.touchX;
        switch (action.id) {
            case "bag": return 0.957f;
            case "close_ui": return 0.949f;
            case "use_tool": return 0.883f;
            case "sprint": return 0.755f;
            case "starbay": return 0.761f;
            case "lomi_trace": return 0.831f;
            case "camera": return 0.090f;
            case "emote": return 0.038f;
            case "chat": return 0.142f;
            case "phone": return 0.049f;
            case "tool_wheel":
            case "stow_tool":
            case "meal": return 0.907f;
            default: return action.touchX;
        }
    }

    static float actionY(PadState.ActionSpec action, boolean tablet) {
        if (!tablet) return action.touchY;
        switch (action.id) {
            case "bag": return 0.054f;
            case "close_ui": return 0.044f;
            case "use_tool": return 0.752f;
            case "sprint": return 0.835f;
            case "camera":
            case "emote":
            case "chat": return 0.920f;
            case "phone": return 0.058f;
            case "tool_wheel":
            case "stow_tool": return 0.547f;
            case "meal": return 0.423f;
            case "starbay":
            case "lomi_trace": return 0.056f;
            default: return action.touchY;
        }
    }
}
