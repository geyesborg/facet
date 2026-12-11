# Iteration ready — 2026-12-10 20:05 CST

## Branch
`devin/1796941901-combined-menu-debug` @ `442933e3` (fboRecreate REVERTED — it harmed screen transitions and cured nothing)

## What changed
1. fboRecreate removed; the settle legs are back to plain same-size resize re-application (harmless).
2. Census now prints the consumption-seat discriminators per group: `full=` `annPend=` `init=` plus the existing `gen=consumed/announced`.

## Verdict key for the corrupt pre-resize menu lines (widgets/logo ids)
- `full=false annPend=true` → conversion never runs though the source sits ready → the lookup/memo seat
- `full=false annPend=false` → the announced source was lost before conversion (eviction/invalidateRenderedTexture/prune) → the lifecycle seat
- `full=true` → mirror content is FINE and the corruption is downstream of content after all (descriptor/view/sampler binding layer)

## What to test
Stock instance, windowed, no manual resize, corrupt first-appearance menu: FACET_MENU_GROUP lines for the widgets/logo/font texture ids.
