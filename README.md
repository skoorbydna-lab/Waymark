# Waymark

Follow GPX routes (e.g. from Outdooractive) on your phone and on a Pixel Watch, using free OpenStreetMap maps and GPS.

## Install
Download from the **latest** release:
- **Waymark.apk** – open it on the phone to install.
- **Waymark-Watch.apk** – install on the watch with Wear Installer 2 or `adb`.

Both use the same signing key, so the phone can send routes to the watch.

## Use
1. In Outdooractive, export or share a route as a **GPX file** and open it with Waymark (or tap **Import GPX file**).
2. Tap **Send to watch**. The route is stored on the watch, so you can then leave the phone at home.
3. Tap **Start** on the phone, or tap the route on the watch.

**Watch buzzes:** 2 = turn left, 3 = turn right, 4 = turn around, long double buzz = off route (repeated up to 3 times, a minute apart), single short = back on route.
On the watch, tap the map to change zoom (150 m – 1.2 km). Long-press to stop.

## How the watch saves battery
- The GPS rate adapts. It's slow on long straight stretches (up to every 30 s walking / 15 s running with Battery saver on) and speeds up to every 2–3 s near turns, near the finish, or when you might be off route.
- There are no map tiles, network use, compass or heart-rate sensor. The route is drawn as plain lines on black, which is cheap on the OLED screen.
- The screen is never forced on and no wake locks are held. Alerts are vibrations, and a watch-face icon takes you back to the app.
- GPS stops as soon as you reach the finish.
- If another app (e.g. Fitbit exercise tracking) is already using GPS, Waymark reuses those fixes for free.

## Maps (phone)
The map has an OpenTopoMap (topo) or OpenStreetMap (street) style. Tiles you've viewed are cached (up to ~600 MB), so scroll along the route at home on Wi-Fi to have it available offline. The watch doesn't need any map tiles.

Turns are worked out from the shape of the track (bends of 45° or more), not from map data. A winding path may give the odd extra "bear left/right".
