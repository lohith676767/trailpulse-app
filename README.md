# TrailPulse v1.3 — Dynamic Relative Scale, Accurate Road Snapping & Power-Gap Tracking

## What's New in v1.3 (Preserves All Stored History)
- **Dynamic Relative Logarithmic Scale**: Automatically adapts from the shortest to longest stop in your selected view (`Today`, `7D`, `30D`, or `All`) with a continuous gradient bar and live min-to-max tick labels—no more capping at 48h!
- **Relative Repeat-Visit Sizing + Hide #1 Toggle**: Bubble size scales relatively to your most-visited place, and **Hide #1** lets you temporarily hide your dominant place (like Home) so College, Theatres, and Hangouts show full color contrast.
- **Phone-Off / Reboot Gap Detection**: Records `SHUTDOWN` and `BOOT` events, draws dashed gray jump lines on the map when your phone turns off in one place and on in another, and logs `🔌 Phone Off / Reboot Gap` entries with distance and duration in your Timeline.
- **High-Accuracy Chunked OSRM Road Snapping**: Sends per-point GPS accuracy `radiuses` and `timestamps` in overlapping 75-point chunks (`tidy=true`, `gaps=split`) and caches snapped roads in SQLite for offline viewing.
- **100% Data-Safe In-Place Upgrade**: Uses the exact same signing key (`trailpulse-debug.jks`) and non-destructive SQLite v3 migration (`ALTER`/new tables only), so installing v1.3 over v1.2 keeps every stored point and place name intact.
