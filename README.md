# TrailPulse v1.1 — Build `.apk` via GitHub Actions

## What's New in v1.1
- **6-Tier Logarithmic Dwell-Time Color Scale**: Blue (`<15m`) -> Teal (`15m–1h`) -> Green (`1–4h`) -> Amber (`4–12h`) -> Orange (`12–48h`) -> Deep Red (`48h+`).
- **Repeat-Visit Place Clustering (`40m`)**: Groups return visits to the same location and scales circle size by visit count, showing Total Time, Visit Count, and Average Stay on tap.
- **Route Frequency Lines**: Splits chronological trips at 30-min gaps and alpha-blends polylines so daily commute corridors automatically appear darker than one-off trips.
- **Time-Window Tabs (`Today` | `7D` | `30D` | `All`)**: Switch between today's exact path and multi-day/all-time habits.
- **In-Place Upgrade**: Keeps the same package ID (`com.trailpulse.tracker`) and SQLite schema so installing over v1.0 preserves your logged history.

## How to Update Your GitHub Repo
1. Extract `TrailPulse_Android_Project.zip` and overwrite the files in your local GitHub repo folder.
2. Push to `main`:
   ```bash
   git add .
   git commit -m "Log scale, repeat visits, and time filters"
   git push
   ```
3. Download the new `TrailPulse-debug-apk` from the **Actions** tab and install `app-debug.apk` directly over your existing app.
