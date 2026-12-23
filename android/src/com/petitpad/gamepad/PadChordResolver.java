package com.petitpad.gamepad;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Resolves one Android input frame. PadState serializes calls and publishes the result. */
final class PadChordResolver {
    static final long CHORD_GRACE_MS = 70;
    private final Set<String> prevPressed = new HashSet<>();
    private PadState.ActionFrame steady;
    private final Set<String> modifierUsed = new HashSet<>();
    private final Set<String> consumedKeys = new HashSet<>();
    private final Set<String> activeChords = new HashSet<>();
    private final Map<String, Long> pendingSingles = new HashMap<>();
    private final Set<String> committedSingles = new HashSet<>();

    long nextDeadline() {
        long deadline = Long.MAX_VALUE;
        for (long pending : pendingSingles.values()) deadline = Math.min(deadline, pending);
        return deadline;
    }

    static String bindingIdentity(String chord) {
        int plus = chord.indexOf('+');
        if (plus < 0) return chord;
        String first = chord.substring(0, plus), second = chord.substring(plus + 1);
        return first.compareTo(second) <= 0 ? chord : second + "+" + first;
    }

    PadState.ActionFrame step(Set<String> pressed, Map<String, String> bindings,
                              Map<String, PadState.ActionSpec> actions, long now) {
        // Only axes changed. Bindings are immutable between reset() calls.
        if (steady != null && prevPressed.equals(pressed) && now < nextDeadline()) return steady;
        Set<String> justPressed = new HashSet<>(pressed);
        justPressed.removeAll(prevPressed);
        Set<String> justReleased = new HashSet<>(prevPressed);
        justReleased.removeAll(pressed);

        consumedKeys.removeAll(justReleased);

        Map<String, String[]> chords = new LinkedHashMap<>();
        List<String[]> singles = new ArrayList<>();
        Set<String> modifiers = new HashSet<>();
        Set<String> triggers = new HashSet<>();

        for (Map.Entry<String, String> entry : bindings.entrySet()) {
            String actId = entry.getKey();
            String norm = PadState.normalizeChord(entry.getValue());
            if (norm.isEmpty() || !actions.containsKey(actId)) {
                continue;
            }
            int plus = norm.indexOf('+');
            if (plus > 0) {
                String mod = norm.substring(0, plus);
                String key = norm.substring(plus + 1);
                String identity = bindingIdentity(norm);
                String[] existing = chords.get(identity);
                // Keep legacy preferences intact. If they contain the same pair twice,
                // prefer its default action, and never pick a conflicting tool press.
                if (existing == null || (!ToolAim.ACTION.equals(actId)
                        && (ToolAim.ACTION.equals(existing[0])
                        || identity.equals(bindingIdentity(actions.get(actId).defaultChord))))) {
                    chords.put(identity, new String[]{actId, mod, key});
                }
            } else {
                singles.add(new String[]{actId, norm});
            }
        }

        for (String[] chord : chords.values()) {
            modifiers.add(chord[1]);
            triggers.add(chord[2]);
        }
        Set<String> held = new HashSet<>();
        Set<String> tapped = new HashSet<>();
        Set<String> nextActiveChords = new HashSet<>();

        for (String[] c : chords.values()) {
            String actId = c[0], mod = c[1], key = c[2];
            PadState.ActionSpec spec = actions.get(actId);
            if (pressed.contains(mod) && pressed.contains(key)) {
                modifierUsed.add(mod);
                // A single already delivered cannot be taken back. The attempted modifier
                // still should not turn into its own single when released.
                if (committedSingles.contains(key)
                        || (justPressed.contains(mod) && now > pendingSingles.getOrDefault(key, Long.MAX_VALUE))) continue;
                if (modifiers.contains(key)) modifierUsed.add(key);
                consumedKeys.add(key);
                pendingSingles.remove(key);
                nextActiveChords.add(actId);
                if ("hold".equals(spec.mode)) {
                    held.add(actId);
                } else if (!activeChords.contains(actId)) {
                    tapped.add(actId);
                }
            }
        }

        activeChords.clear();
        activeChords.addAll(nextActiveChords);

        for (String[] s : singles) {
            String actId = s[0], key = s[1];
            PadState.ActionSpec spec = actions.get(actId);
            if (modifiers.contains(key)) {
                if ("hold".equals(spec.mode)) {
                    if (pressed.contains(key) && !modifierUsed.contains(key)) {
                        held.add(actId);
                    }
                } else {
                    if (justReleased.contains(key) && !modifierUsed.contains(key)) {
                        tapped.add(actId);
                    }
                }
                continue;
            }
            if (consumedKeys.contains(key)) {
                continue;
            }
            if (triggers.contains(key)) {
                if (justPressed.contains(key)) pendingSingles.putIfAbsent(key, now + CHORD_GRACE_MS);
                Long deadline = pendingSingles.get(key);
                boolean commit = deadline != null && (now >= deadline || justReleased.contains(key));
                if (commit) committedSingles.add(key);
                if ("hold".equals(spec.mode)) {
                    if (pressed.contains(key) && committedSingles.contains(key)) held.add(actId);
                    if (commit && justReleased.contains(key)) tapped.add(actId);
                } else if (commit) {
                    tapped.add(actId);
                }
                continue;
            }
            if ("hold".equals(spec.mode)) {
                if (pressed.contains(key)) {
                    held.add(actId);
                }
            } else {
                if (justPressed.contains(key)) {
                    tapped.add(actId);
                }
            }
        }

        modifierUsed.removeAll(justReleased);
        pendingSingles.keySet().removeAll(committedSingles);
        pendingSingles.keySet().removeAll(justReleased);
        committedSingles.removeAll(justReleased);
        prevPressed.clear();
        prevPressed.addAll(pressed);

        Set<String> activeModifiers = new HashSet<>();
        for (String m : modifiers) {
            if (pressed.contains(m)) {
                activeModifiers.add(m);
            }
        }

        steady = new PadState.ActionFrame(held, java.util.Collections.emptySet(), activeModifiers);
        return tapped.isEmpty() ? steady : new PadState.ActionFrame(held, tapped, activeModifiers);
    }

    void reset() {
        steady = null;
        prevPressed.clear();
        modifierUsed.clear();
        consumedKeys.clear();
        activeChords.clear();
        pendingSingles.clear();
        committedSingles.clear();
    }
}
