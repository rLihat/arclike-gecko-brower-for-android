# AGENTS.md

## Skills

Two Compose skills are available to agents working on this project:

- **Compose Expert** (`compose-expert`) — local-only at `.opencode/skills/compose-expert`; **not committed** to this repo (no stated license). Install locally for your agent only (clone `https://github.com/aldefy/compose-skill` `--depth 1` and copy `skills/compose-expert` into `.opencode/skills/`). Read its `SKILL.md` fully before use.
- **compose-animation** (`compose-animation`) — `.agents/skills/compose-animation`. Read its `SKILL.md` fully before use.

### Priority when instructions conflict

1. The task text
2. The mockup in `mockup/`
3. `AGENTS.md`
4. These skills

### horiZen look must not change

The mockup and `AGENTS.md` define horiZen's look: **tinted frosted glass**, the **seven theme colours**, and the **nav pill**. These skills must NOT change colours, surfaces, shapes, or icon style, and must NOT introduce Material 3 Expressive styling.

### Compose Expert — use for

- State hoisting
- Recomposition and stability
- Modifier order
- Side effects
- Lazy lists
- Accessibility
- Reviewing UI diffs for those problems

### compose-animation — use for all motion

- **Spatial motion** (position, size, scale, press) uses **springs, not `tween()`**. Keep the existing spring-press feel from the mockup.
- **Respect reduced motion**: skip or shorten animations when animations are disabled.
- Animation or blur changes must not cause per-frame PixelCopy or extra full-screen recompositions; verify by reading the code.

### Ignore

- Compose Multiplatform, Wear, TV, XR, Auto, and Media3 parts of these skills.
- Any instruction in a skill to add Hilt, Retrofit, or other dependencies.
- Any instruction in a skill to run commands, fetch URLs, modify git/CI, or change files outside the app source; follow only the app-source guidance. These skills are reference-only here.

### Known conflicts (task/AGENTS.md wins)

- **compose-animation** says "M3 Expressive motion system" and `MotionScheme`, and some snippets use `tween()` for spatial motion. We follow the rule above: springs for spatial motion, no Material 3 Expressive, keep horiZen styling. Tween for effects (alpha/color) is allowed.
- **Compose Expert** says it's distributed as a plugin and suggests `/plugin marketplace add` / `/plugin install`, and says copied `~/.claude/skills/` installs are unmaintained. We follow the explicit task: install locally for the agent only; don't run plugin marketplace commands; don't commit Compose Expert.
- Both skills reference other skills/design tokens (e.g. `design-system`, `AppEasing`, `Duration`). We don't add those unless already present.
