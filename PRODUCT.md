# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Users
- Primary: the owner of a 2026 Hyundai Ioniq 5 Limited (US, Premium Blue Link), on a Galaxy S25 and a Pixel Fold. Technical, detail-oriented, uses the app daily.
- Android Auto use (confirmed): while driving (quick glances), parked at a charger, and before setting off.

## Product Purpose
An unofficial, open-source Android client for Hyundai Blue Link that is better than the official MyHyundai app: faster status, clearer controls, and owner insights (trips, charging, battery health) the official app lacks. Success: the owner reaches for BlueDeck instead of MyHyundai for every car task.

## Positioning
Built on the community Blue Link endpoints, with a real 3D model of the owner's car, on-device history (trips, charges, 12V, battery health) and phone-native surfaces (widgets, tiles, foldable layouts, Android Auto, Wear OS). No backend server; data stays on the phone except opt-in ABRP.

## Operating Context
- Phone app (Compose), widgets, Quick Settings tiles, shortcuts, Wear OS companion, Android Auto (Car App Library, IOT category, template-constrained UI).
- Android Auto glance priorities (confirmed): battery and range, trips and efficiency, car health (tires, 12V, warnings).
- Android Auto commands (confirmed): lock and climate are allowed there too, not read-only.

## Capabilities and Constraints
- No public Hyundai API; unofficial endpoints. Every live request can wake the car and counts against a daily request budget (default 20); background features use cached status.
- Unlock and climate start elsewhere require device authentication; remote commands must never be reachable by other apps.
- Android Auto UI is limited to Car App Library templates; the host draws the chrome.

## Brand Commitments
- Name: BlueDeck. Dark, Tesla-like look on the phone; neutral controls, no one-sided accent bars, no emoji (see DESIGN.md).
- The car model is "Hyundai Ioniq 5 – Lowpoly" by andikapratamaw, CC BY 4.0 (credit required where the 3D model is shown).

## Evidence on Hand
- Owner's own surround-view snapshots and status data (private; never publish).
- No testimonials, metrics or press; do not invent any.

## Product Principles
- Never wake the car without a reason the owner chose.
- Show the answer, not the data: one glance should tell the owner whether the car is fine.
- Commands are deliberate and confirmed; status is instant.
- Phone-native over web-like: use each Android surface the way it is meant to be used.
