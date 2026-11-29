# TrailPulse v1.2 — Adaptive GPS Trail, Road Snapping & Timestamped Log

## What's New in v1.2
- **Adaptive Refresh + Corner Detection**: Automatically switches between **2 min (Still)**, **25 s (Walking)**, and **12 s (Vehicle/Transit)**, logs points on `>= 20°` turns or `>= 75 m` distance, filters GPS teleport spikes, and uses hardware `Significant Motion` to wake instantly when you leave a stop.
- **Stop-Only Bubbles + Smooth Transit Lines**: Only genuine stops (`>= 3 min`) draw dwell-time bubbles; moving fixes render as clean alpha-blended transit lines.
- **Optional Road Snapping (`Snap Roads: ON/OFF`)**: Snaps driving polylines to OpenStreetMap roads via OSRM when online, with automatic offline fallback.
- **Timestamped Timeline Log + Place Naming**: Tap a bubble twice to label places (*Home*, *College*, *T. Nagar*), view your chronological log with exact arrival/departure timestamps, and **Export CSV / GPX** to Downloads or **Import CSV** to restore history anytime.
- **Fixed Debug Signing Key (`app/trailpulse-debug.jks`)**: After installing v1.2 once, all future GitHub Actions builds use the same signature so updates install in-place without wiping your database.
