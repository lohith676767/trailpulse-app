# TrailPulse — Build `.apk` via GitHub Actions (No Android Studio Needed)

## How to Build Your `.apk` on GitHub
1. Create a new repository on [GitHub](https://github.com/new) (e.g., `trailpulse-app`).
2. Extract `TrailPulse_Android_Project.zip` and push/upload everything **inside** the `TrailPulseApp/` folder to the root of your repo (make sure `.github/workflows/build-apk.yml`, `app/`, `build.gradle.kts`, and `settings.gradle.kts` are at the repository root).
   ```bash
   cd TrailPulseApp
   git init
   git add .
   git commit -m "Initial TrailPulse Android app"
   git branch -M main
   git remote add origin https://github.com/<YOUR_USERNAME>/trailpulse-app.git
   git push -u origin main
   ```
3. Open your repository on GitHub and click the **Actions** tab.
4. Wait ~2 minutes for **Build TrailPulse APK** to turn green.
5. Click the completed run, scroll to **Artifacts**, and download **TrailPulse-debug-apk** (unzip it to get `app-debug.apk`).
6. Transfer `app-debug.apk` to your Android phone and install it (enable *Install unknown apps* if prompted).

## App Features
- **One-Time Startup Permissions**: Prompts once on first launch for Precise Location, Background Location (*Allow all the time*), and Notifications.
- **2-Minute Background GPS Wakeup**: Foreground service (`LocationTrackingService`) with partial `WakeLock` and high-accuracy `FusedLocationProviderClient` every 120 seconds, auto-resuming after reboot.
- **Dwell-Time Color Scale**: Clusters stationary fixes within 25m and colors stops from Blue (<5m) -> Teal (15m) -> Amber (30m) -> Orange (45m) -> Red (60m+) on an OpenStreetMap overlay (no API key required).
- **Freeze & Stop Anytime**: Freeze your current location or stop/restart tracking anytime in-app or from the persistent notification.
