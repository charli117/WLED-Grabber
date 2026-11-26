# Upstream provenance

- Repository: `https://github.com/nextlevelbuilder/ui-ux-pro-max-skill`
- Imported release: `v2.15.0`
- Imported commit: `a38d04c3d5c298c851dbe5e6ee1965ee3de42cb5`
- Upstream `skill.json` version: `2.13.0`
- Upstream CLI package version: `2.5.0`
- Imported on: `2026-08-27`
- License: MIT (`LICENSE` is vendored beside this file)

## Import boundary

This platform distribution intentionally vendors only the `ui-ux-pro-max` orchestrator's runtime assets:

- generated portable `SKILL.md`
- `data/`
- `references/quick-reference.md`
- `references/pro-rules.md`
- runtime Python modules under `scripts/` (with trailing whitespace normalized only)

It intentionally does **not** import the upstream sibling skills (`design-system`, `design`, `ui-styling`, `brand`, `banner-design`, `slides`) because the Nexus catalog already contains independently governed skills such as `design-system`. The platform-facing id is namespaced as `nexus-ui-ux-pro-max` so it can coexist with project/user-installed `ui-ux-pro-max` without tripping managed-skill collision safeguards.

## Allowed local transformations

The vendored runtime assets are unchanged except for these reviewed transformations:

- Render the upstream universal template, then replace the public id/title/description and every script root with `nexus-ui-ux-pro-max` / `.agents/skills/nexus-ui-ux-pro-max/`.
- Add license and provenance metadata to the generated `SKILL.md`.
- Apply Markdown formatting plus three wording-only cleanups: point the no-Python fallback at `references/quick-reference.md`, distinguish the two final-review checklists, and remove the duplicate mobile contrast bullet.
- Strip trailing whitespace from `scripts/design_system.py`; executable Python tokens and behavior remain unchanged.

No other local transformations are permitted without updating this file and the regression evidence.

## Refresh procedure

1. Pin and review a new upstream commit/release.
2. Regenerate the universal template and reapply only the transformations declared above.
3. Copy only the runtime asset boundary above; do not copy sibling skills or upstream test fixtures into the Agent image.
4. Run the platform catalog tests, Agent image skill self-heal tests, Python smoke tests, typecheck, and build.
