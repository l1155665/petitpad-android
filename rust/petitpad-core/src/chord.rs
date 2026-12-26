//! Single-key / chord resolver with 70ms grace period and modifier protection.
//! Aligned 1:1 with `PadChordResolver.java`.

use std::collections::{BTreeMap, BTreeSet};

pub const CHORD_GRACE_MS: i64 = 70;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ActionMode {
    Tap,
    Hold,
}

#[derive(Debug, Clone, Copy)]
pub struct ActionSpecRef<'a> {
    pub id: &'a str,
    pub mode: ActionMode,
    pub default_chord: &'a str,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ActionFrame {
    pub held: BTreeSet<String>,
    pub tapped: BTreeSet<String>,
    pub active_modifiers: BTreeSet<String>,
}

#[derive(Debug, Default)]
pub struct PadChordResolver {
    prev_pressed: BTreeSet<String>,
    steady: Option<ActionFrame>,
    modifier_used: BTreeSet<String>,
    consumed_keys: BTreeSet<String>,
    active_chords: BTreeSet<String>,
    pending_singles: BTreeMap<String, i64>,
    committed_singles: BTreeSet<String>,
}

pub fn binding_identity(chord: &str) -> String {
    match chord.split_once('+') {
        Some((first, second)) => {
            if first <= second {
                chord.to_string()
            } else {
                format!("{second}+{first}")
            }
        }
        None => chord.to_string(),
    }
}

impl PadChordResolver {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn next_deadline(&self) -> i64 {
        self.pending_singles.values().copied().min().unwrap_or(i64::MAX)
    }

    pub fn reset(&mut self) {
        self.steady = None;
        self.prev_pressed.clear();
        self.modifier_used.clear();
        self.consumed_keys.clear();
        self.active_chords.clear();
        self.pending_singles.clear();
        self.committed_singles.clear();
    }

    pub fn step(
        &mut self,
        pressed_slice: &[&str],
        bindings: &[(&str, &str)],
        specs: &[ActionSpecRef<'_>],
        now: i64,
    ) -> ActionFrame {
        let pressed: BTreeSet<String> = pressed_slice.iter().map(|s| (*s).to_string()).collect();
        if let Some(ref steady) = self.steady {
            if self.prev_pressed == pressed && now < self.next_deadline() {
                return steady.clone();
            }
        }

        let just_pressed: BTreeSet<String> =
            pressed.difference(&self.prev_pressed).cloned().collect();
        let just_released: BTreeSet<String> =
            self.prev_pressed.difference(&pressed).cloned().collect();

        for key in &just_released {
            self.consumed_keys.remove(key);
        }

        let spec_map: BTreeMap<&str, ActionSpecRef<'_>> = specs.iter().map(|s| (s.id, *s)).collect();
        let mut chords: BTreeMap<String, (&str, &str, &str)> = BTreeMap::new();
        let mut singles: Vec<(&str, &str)> = Vec::new();
        let mut modifiers: BTreeSet<&str> = BTreeSet::new();
        let mut triggers: BTreeSet<&str> = BTreeSet::new();

        for &(act_id, raw_chord) in bindings {
            let norm = raw_chord.trim();
            if norm.is_empty() || !spec_map.contains_key(act_id) {
                continue;
            }
            if let Some((mod_key, trigger)) = norm.split_once('+') {
                let identity = binding_identity(norm);
                let replace = match chords.get(&identity) {
                    None => true,
                    Some(&(existing_id, _, _)) => {
                        let spec = spec_map[act_id];
                        act_id != crate::tool_aim::ACTION
                            && (existing_id == crate::tool_aim::ACTION
                                || identity == binding_identity(spec.default_chord))
                    }
                };
                if replace {
                    chords.insert(identity, (act_id, mod_key, trigger));
                }
            } else {
                singles.push((act_id, norm));
            }
        }

        for &(_, mod_key, trigger) in chords.values() {
            modifiers.insert(mod_key);
            triggers.insert(trigger);
        }

        let mut held = BTreeSet::new();
        let mut tapped = BTreeSet::new();
        let mut next_active_chords = BTreeSet::new();

        for &(act_id, mod_key, trigger) in chords.values() {
            let spec = spec_map[act_id];
            if pressed.contains(mod_key) && pressed.contains(trigger) {
                self.modifier_used.insert(mod_key.to_string());
                let pending_deadline = self.pending_singles.get(trigger).copied().unwrap_or(i64::MAX);
                if self.committed_singles.contains(trigger)
                    || (just_pressed.contains(mod_key) && now > pending_deadline)
                {
                    continue;
                }
                if modifiers.contains(trigger) {
                    self.modifier_used.insert(trigger.to_string());
                }
                self.consumed_keys.insert(trigger.to_string());
                self.pending_singles.remove(trigger);
                next_active_chords.insert(act_id.to_string());
                if spec.mode == ActionMode::Hold {
                    held.insert(act_id.to_string());
                } else if !self.active_chords.contains(act_id) {
                    tapped.insert(act_id.to_string());
                }
            }
        }

        self.active_chords = next_active_chords;

        for &(act_id, key) in &singles {
            let spec = spec_map[act_id];
            if modifiers.contains(key) {
                if spec.mode == ActionMode::Hold {
                    if pressed.contains(key) && !self.modifier_used.contains(key) {
                        held.insert(act_id.to_string());
                    }
                } else if just_released.contains(key) && !self.modifier_used.contains(key) {
                    tapped.insert(act_id.to_string());
                }
                continue;
            }
            if self.consumed_keys.contains(key) {
                continue;
            }
            if triggers.contains(key) {
                if just_pressed.contains(key) {
                    self.pending_singles
                        .entry(key.to_string())
                        .or_insert(now + CHORD_GRACE_MS);
                }
                let commit = self
                    .pending_singles
                    .get(key)
                    .is_some_and(|&d| now >= d || just_released.contains(key));
                if commit {
                    self.committed_singles.insert(key.to_string());
                }
                if spec.mode == ActionMode::Hold {
                    if pressed.contains(key) && self.committed_singles.contains(key) {
                        held.insert(act_id.to_string());
                    }
                    if commit && just_released.contains(key) {
                        tapped.insert(act_id.to_string());
                    }
                } else if commit {
                    tapped.insert(act_id.to_string());
                }
                continue;
            }
            if spec.mode == ActionMode::Hold {
                if pressed.contains(key) {
                    held.insert(act_id.to_string());
                }
            } else if just_pressed.contains(key) {
                tapped.insert(act_id.to_string());
            }
        }

        for key in &just_released {
            self.modifier_used.remove(key);
            self.pending_singles.remove(key);
            self.committed_singles.remove(key);
        }
        for key in &self.committed_singles {
            self.pending_singles.remove(key);
        }
        self.prev_pressed = pressed;

        let active_modifiers: BTreeSet<String> = modifiers
            .into_iter()
            .filter(|m| self.prev_pressed.contains(*m))
            .map(str::to_string)
            .collect();

        let steady = ActionFrame {
            held: held.clone(),
            tapped: BTreeSet::new(),
            active_modifiers: active_modifiers.clone(),
        };
        let result = if tapped.is_empty() {
            steady.clone()
        } else {
            ActionFrame {
                held,
                tapped,
                active_modifiers,
            }
        };
        self.steady = Some(steady);
        result
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_specs() -> Vec<ActionSpecRef<'static>> {
        vec![
            ActionSpecRef { id: "map", mode: ActionMode::Tap, default_chord: "dpad_up" },
            ActionSpecRef { id: "stow_tool", mode: ActionMode::Tap, default_chord: "l1" },
            ActionSpecRef { id: "starbay", mode: ActionMode::Tap, default_chord: "l1+dpad_up" },
        ]
    }

    #[test]
    fn chord_grace_and_modifier_protection() {
        let bindings = [("map", "dpad_up"), ("stow_tool", "l1"), ("starbay", "l1+dpad_up")];
        let specs = sample_specs();
        let mut r = PadChordResolver::new();

        // Trigger pressed alone waits for CHORD_GRACE_MS
        let f1 = r.step(&["dpad_up"], &bindings, &specs, 100);
        assert!(f1.tapped.is_empty());
        assert_eq!(r.next_deadline(), 170);

        // Modifier arrives within grace -> fires chord, not single or modifier
        let f2 = r.step(&["l1", "dpad_up"], &bindings, &specs, 140);
        assert!(f2.tapped.contains("starbay"));
        assert!(!f2.tapped.contains("map"));

        let f3 = r.step(&[], &bindings, &specs, 200);
        assert!(!f3.tapped.contains("stow_tool"));
        assert!(!f3.tapped.contains("map"));

        // Re-press alone past grace -> fires single
        let _ = r.step(&["dpad_up"], &bindings, &specs, 300);
        let f4 = r.step(&["dpad_up"], &bindings, &specs, 380);
        assert!(f4.tapped.contains("map"));
    }
}
