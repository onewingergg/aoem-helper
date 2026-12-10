# AoEM Helper

Android app that automates building, training and gathering in Age of Empires Mobile by recognising buttons on screen and tapping them.

Warning: automation breaks the game's terms of service and can get an account banned.

## Install
Open the **Releases** page of this repo on your phone, download `AoEM-Helper.apk`, and open it. Allow "install unknown apps" for your browser if Android asks.

## Set up (once)
1. Open AoEM Helper → turn on **Accessibility** (lets it tap). On Android 13+, if the switch is greyed out: Settings → Apps → AoEM Helper → ⋮ → *Allow restricted settings*.
2. Allow the **floating bar** (display over other apps).
3. Tap **Start** for screen reading and pick **Entire screen**.

## Teach it the buttons
In the game, go to each screen, tap 📷 on the floating bar, drag a box around the button, tap **Names**, pick the button, and tap **Save**. The app lists which pictures are still needed:

| Picture | What to capture |
|---|---|
| go_city / go_map | the button that switches to city / world map (as shown when you are on the *other* view) |
| builder_idle | the icon showing a builder is free / a building can be upgraded |
| upgrade_button, upgrade_confirm | the Upgrade button(s) in the building window |
| free_button | the "Free" speed-up button (optional) |
| troops_ready, barracks_idle, train_button | troops-ready bubble, idle barracks icon, Train button |
| search_button, resource_icon, search_go | world map search, the resource type, the Search/Go button |
| gather_button, march_button | Gather on the tile, then March |
| close_x | the X that closes windows (used to recover from errors) |

Then press ▶ in the game. Every task (steps, intervals and match strictness) can be edited in the app, and the Log shows how well each picture matched.
