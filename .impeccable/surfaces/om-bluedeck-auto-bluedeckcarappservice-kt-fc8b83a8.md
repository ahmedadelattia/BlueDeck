---
version: 1
slug: "om-bluedeck-auto-bluedeckcarappservice-kt-fc8b83a8"
primary_target: "app/src/main/java/com/bluedeck/auto/BlueDeckCarAppService.kt"
related_targets: []
---

# Android Auto surface

Scope: BlueDeck's Android Auto app (Car App Library 1.4.0, IOT category). Mode: Operate. Platform: android (projected; the host draws all chrome, fonts and colours).
Audience and job: the owner, glancing while driving, parked at a charger, or before setting off. Priorities: battery and range, trips and efficiency, car health. Lock and climate allowed, always behind a confirmation screen.
Constraints: templates only (Tab, Pane, List, Grid, Message); images via CarIcon bitmaps; no extra car wakes (cached status, refresh is explicit and counted against the request budget); works on hosts below car API 6 with a fallback.

## Direction contract
THESIS: One glance answers "is my car fine and how far can I go". Refuses the one-long-text-list default.
OWN-WORLD: Host template chrome; BlueDeck's own voice lives in authored bitmaps: the owner's car render in their paint, a horizontal charge bar (SOC fill with a limit tick), tire tiles with big PSI numerals. Neutral greys on the host's dark surface; one green for charge, one red only for warnings.
STORY: Driver opens BlueDeck, sees car + range + lock state on the first tab, flips to Trips for today's efficiency or Health for tires and 12V, and can lock or start climate with a confirmed tap.
FIRST VIEWPORT: Tab "Car": Pane with the car render as the large image; rows: range and SOC (title), lock state and freshness, climate state, charging state when plugged; actions Lock/Unlock and Climate; header action Refresh.
FORM: Tabbed dashboard (Car, Charging, Trips, Health); seed: none (pinned) "template-constrained: ListTemplate/GridTemplate/PaneTemplate/TabTemplate/MessageTemplate".
FINISH: "unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, DESIGN.md, and every shipping raster carrying its provenance"
