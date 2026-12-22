# G1: the official app's features and ours

The official app is Even G1 1.6.5. "Built" means written and wired into the app. Nothing here has run on real G1
glasses; the simulator is made from the same public notes as the driver.

| Official app | Here | State |
|---|---|---|
| Even AI: hold the left bar, answer scrolls, taps page | Even AI, any provider | Built |
| "Hey Even" wake word | - | Missing: the official app listens on the phone; it needs a wake-word engine (a new dependency) |
| Translate, translation level and original head-up | Translate | Built |
| Transcribe | Transcribe | Built. Check on hardware that no blank line appears between lines 2 and 3 |
| Teleprompter: auto, manual, follow the speaker | Teleprompt | Built |
| Navigate with turn arrow, small and wide map | Navigate | Built. The position arrow on the wide map is drawn into the map |
| Dashboard: time, weather, units, date order, three layouts | Dashboard | Built |
| Dashboard panes: quick notes, calendar, news, stocks, map | Dashboard | Built. Stocks have no course picture (no history provider) |
| Dashboard pane: health | - | Missing: no public description of its data |
| Quick notes: four on the dashboard | Notes | Built: the first four, pinned first |
| Quick notes: recorded on the glasses, transcribed on the phone | Notes | Built. The audio itself is not kept |
| Quick note dictated with live text | Notes, "Dictate a note" | Built |
| Notifications: per app, removal, time on screen | Notifications | Built. Apps are filtered on the phone (I132) |
| Notifications: calls, calendar, iOS mail switches | - | Not needed on Android: they arrive as notifications of their apps |
| Brightness, automatic brightness | Display | Built |
| Head-up angle, dashboard on or off, level position | Display | Built |
| Picture height and distance | Display | Built. No live preview while dragging |
| Double tap action | Display | Built |
| Wear detection, silent mode | Display | Built |
| Language of the glasses | Display | Built |
| Battery, case, charging, firmware versions | Home, Devices | Built |
| Firmware update | - | Locked, as for the G2 |
| Reset, unpair the glasses, brightness calibration per arm | - | Left out on purpose: they can erase pairing or factory data |

First checks on hardware: a text page, a notification, Even AI, then Translate (does the microphone open first?),
the teleprompter, and a short navigation trip.
