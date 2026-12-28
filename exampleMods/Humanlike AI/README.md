# Humanlike AI

An extension mod for Unciv that makes AI civilizations play more like people.

## Install

1. Copy this folder (`Humanlike AI`, containing `jsons`) into the game's `mods` folder - on desktop that is next to the .jar.
2. Start a **new game** with the *Civ V - Gods & Kings* base ruleset and tick **Humanlike AI** under the extension mods.

## What changes

| Behaviour | Where | Needs this build |
|---|---|---|
| Leaders have stronger characters: warmongers, loyal friends and backstabbers are easier to tell apart | `Personalities.json` | no |
| In wartime they build troops instead of wonders; they react to unhappiness and an empty treasury | `Personalities.json` | no |
| Leaders with low expansion focus play "tall" and stop building settlers at 5 cities | `Personalities.json` | no |
| Research works towards a goal several techs ahead, and is re-planned as the situation changes | `aiResearchGoalDepth` | **yes** |
| Each civ has its own tastes, so the same leader plays differently from game to game | `aiDecisionVariation` | **yes** |
| They remember captured cities and betrayals, and take revenge when strong enough | `aiGrudgeWeight` | **yes** |
| When they're clearly stronger, border cities they can see are undefended tempt them; garrisons deter them | `aiOpportunismWeight` | **yes** |
| Units don't throw themselves away in bad trades, unless they are defending their homeland | `aiCarefulTactics` | **yes** |

Mod files can't contain code, so the rows marked **yes** rely on switches added to this repository's Unciv.
A stock Unciv ignores them and uses only the first three rows.
With *Civ V - Vanilla*, whose leaders have no personalities, only the rows marked **yes** have an effect.

## Tuning

The switches are in `jsons/ModOptions.json`. Set one to `0` (or `false`) to turn that behaviour off, or raise it to exaggerate it.
Garrisoning your border cities is the simplest defence against opportunists.

`Personalities.json` replaces the original leaders, so load order matters if you combine this with another mod that also changes them.
