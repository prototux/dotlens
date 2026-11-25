# First hardware test: checklist

The first time DotLens meets a real G2 and R1 (decision D43). Everything before this ran on the simulator,
so expect failures: each one you record with its capture is worth more than a pass. Install first:
[INSTALL.md](INSTALL.md).

Work top to bottom. Each phase builds on the one before; when a phase fails badly (no link at all), stop and
send what you captured rather than going on.

## The test sheet

Fill this in once per session:

| | |
|---|---|
| Date, place | |
| Build (`<version>-<hash>` from the APK name) | |
| Phone model, Android version | |
| Desktop: distribution, BlueZ version (`bluetoothctl --version`) | |
| G2 firmware, left / right (Glasses > Firmware screen) | |
| R1 firmware | |
| Battery optimisation for DotLens: Unrestricted / Optimised | |
| Official Even app: force-stopped / uninstalled / its phone's Bluetooth off | |

In the **Result** column write `pass`, `fail`, `skip` or `n/a`, plus a short note and the time of a failure
(`fail 14:32:10 notification shown twice`). The time lets the logs be matched to what you saw.

## Capturing a failure

The **Capture** column uses these codes. Collect them right after the failure, before trying again.

**Before the session, turn on the frame trace** (no computer or adb needed): Settings > Console > **Frame trace**.
It keeps the last 3000 messages to and from each lens in memory, and the debug bundle then carries them as
`frame-trace.jsonl` (time, lens, direction, service id, flags, msgId, raw hex). It is off by default and off again
after the app restarts, because the frames hold what the glasses show (notification text, transcripts); turning it
off deletes what it held. With it on, a bundle shows which request went unanswered and on which lens, which the log
alone could not (hardware test 1).

| Code | What | How |
|---|---|---|
| **T** | the time | the clock time (hh:mm:ss) you saw it, in the Result column |
| **S** | the screen | a screenshot of the named screen (phone: power + volume down) |
| **P** | the glasses | a photo through the lens if the display is wrong (hard, but often decisive) |
| **B** | debug bundle | Settings > Console > **Export debug bundle**: it lands in Downloads (share it from the phone's Files app; no computer needed). It holds the last 5000 log lines (frequent link metrics are summarised there, all of them are in `link-metrics.jsonl`) and, with the frame trace on, `frame-trace.jsonl`. `scripts/pull-debug.sh` still fetches it over adb if you prefer |
| **L** | app log | `scripts/pull-debug.sh --logcat` (the app must still be running) |
| **H** | HCI snoop log | see below; needed for anything about the link, frames, acks, or a gesture that did nothing |
| **R** | hwcheck report | the JSON `dotlens hwcheck` wrote (desktop only) |

`scripts/pull-debug.sh` puts everything in `hw-reports/raw/<UTC time>/` (ignored by git). These files are raw: they
can hold notification text, transcripts and Bluetooth addresses. The `dotlens hwcheck` report is already scrubbed
(addresses shortened) and can go into `hw-reports/` directly.

### Android HCI snoop log (exact steps)

1. Developer options must be on: Settings > About phone > tap **Build number** seven times.
2. Settings > System > Developer options > **Enable Bluetooth HCI snoop log** > **Enabled** (not "Enabled
   Filtered": the filtered log drops the payloads we need). On some phones it is a plain switch.
3. Turn Bluetooth **off and on again**: the log starts when Bluetooth starts. Let DotLens reconnect.
4. Reproduce the failure and note the time.
5. On the computer: `scripts/pull-debug.sh --hci` (add `--logcat` while the app runs). It runs `adb bugreport`
   (one to three minutes), extracts `btsnoop_hci.log` into `hci/`, and deletes the bug report, which holds far
   more personal data (`--keep-bugreport` keeps it).
6. When the session is over, set the option back to **Disabled** and toggle Bluetooth: the log records every
   Bluetooth device, not only the glasses.

If no log comes out, the phone keeps it elsewhere (some vendors do); write the phone model in the sheet and send
the bundle without it. Open the log with Wireshark.

### Desktop

- In a second terminal during the test: `sudo btmon -w ~/hci-$(date +%H%M%S).btsnoop` (Ctrl-C to stop).
- Start the desktop app with `--verbose` to see the driver log on the terminal.
- The menu bar's **Debug bundle** (or Settings > Console) saves a bundle like the phone's, without config.toml (I77).

---

## Phase 1: link and pairing

Phone first. The official Even app must be force-stopped or its phone's Bluetooth off (each lens talks to one
device at a time).

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 1.1 | Fresh install, open the app, go through the first run to "Pair your glasses", scan | "Even G2 · XX" with both lenses listed within 20 s | S (pairing step), B, H | |
| 1.2 | Pick the glasses | "Glasses paired"; Home shows both lenses connected, a battery level, within 30 s | T, B, H | |
| 1.3 | Glasses > Firmware screen | both lens versions shown, the same release on both | S | |
| 1.4 | "Pair your ring" (or Glasses > R1 ring > scan), wake the ring, "Use as ring" | ring connected, battery shown; "Register with glasses" succeeds | S (ring card, its diagnosis line), B, H | |
| 1.5 | Swipe the app away from recents, wait 1 min | the link stays (the status notification remains) | T, B | |
| 1.6 | Force-stop DotLens, open it again | both lenses reconnect without a scan, within 15 s | T, B, H | |
| 1.7 | Phone Bluetooth off for 30 s, then on | the app says Bluetooth is off, then reconnects by itself within 15 s of Bluetooth on | T, B, H | |
| 1.8 | Walk out of range (or leave the glasses in another room) for 2 min, come back | lenses show Recovering, then Ready within 15 s of being back in range, no rescan | T, B, H | |
| 1.9 | Glasses into the case, close it for 1 min, take them out | they disconnect, then reconnect by themselves | T, B | |
| 1.10 | Phone screen off in a pocket for 30 min, then open the app | still connected; Console > Metrics shows no recovery (or note how many) | B | |
| 1.11 | Optional, forced Doze: `adb shell dumpsys deviceidle force-idle`, screen off 30 min, then `adb shell dumpsys deviceidle unforce` | link survives; no heartbeat gap in the link metrics | B, H | |
| 1.12 | Ring: leave it still for 10 min, then move it | it sleeps, then reconnects by itself (no rescan) | T, B | |
| 1.13 | Desktop: phone Bluetooth off, desktop app closed, then `dotlens hwcheck --out hw-reports/hwcheck-<date>.json` and follow it | Result: PASS; both lenses ready, notification and calendar item seen | R, desktop HCI log | |
| 1.14 | Desktop, optional long soak: `dotlens hwcheck --hold 60`, answer "y" to the walk-out question and walk out of range once | PASS; each reconnect under 15 s | R | |

## Phase 2: dashboard

Apps > Dashboard (or the dashboard part of Home). Look up (head-up) or use your dashboard gesture to see it.

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 2.1 | Set a calendar source (phone calendar, ICS or CalDAV account), add an event in the next hours, refresh | the event on the glasses' dashboard, right time and title | S, P, B | |
| 2.2 | Weather: Open-Meteo with your city, refresh | current weather and temperature on the dashboard | S, P, B | |
| 2.3 | News: one RSS feed, refresh; browse news on the glasses | headlines appear; browsing shows the next items | P, B, H | |
| 2.4 | Stocks: the stocks proxy, two symbols, refresh | both quotes with price and change | P, B | |
| 2.5 | A feed with fewer than 5 news items | no stale items left over from before (clear-all) | P, B, H | |
| 2.6 | Leave the dashboard 15 min | it refreshes on its interval (the time of the last refresh on the phone changes) | B | |

## Phase 3: notifications

Allow Notification access when asked (system page). If its switch is greyed out ("Restricted setting", an APK
opened from the Files app on Android 13+): Settings > Apps > DotLens > menu (three dots) > Allow restricted
settings, then try again. Notifications screen: pick which apps go to the glasses.

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 3.1 | Notifications > send a test notification | it shows on the glasses within 2 s | T, P, B, H | |
| 3.2 | Allow one messaging app; receive a message | app name, sender, text on the glasses | T, P, B | |
| 3.3 | A long message (over 300 characters), one with emoji, one in another script | readable, cut cleanly, no broken characters | P | |
| 3.4 | A message from an app that is not allowed | nothing on the glasses | B | |
| 3.5 | Notifications master switch off, then a message from an allowed app | nothing on the glasses | B | |
| 3.6 | Five messages in 10 s | all arrive, in order, none twice | T, B, H | |
| 3.7 | Glasses settings > Silent mode on, then a message | nothing on the glasses; off again: they come back | B | |
| 3.8 | Notifications > Forward all apps on, then a message from an app not in the list; off again | on: it shows; off: it does not (D57) | B | |

## Phase 4: menu

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 4.1 | Open the glasses' menu (default: tap, then long press) | the native apps listed | P, H | |
| 4.2 | Turn an app off in Settings > Features | it leaves the glasses' menu (or note if it stays) | P, B | |
| 4.3 | Silent mode from the glasses' menu | the phone's Glasses screen follows | S, B | |
| 4.4 | Reconnect (Bluetooth off/on), open the menu | the same menu as before | P, B | |

## Phase 5: glasses settings

Glasses > Display and gestures.

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 5.1 | Brightness slider to 10, 50, 100 (auto off) | the display follows each step | T, B, H | |
| 5.2 | Auto brightness on | the display adapts to light (cover the sensor) | B | |
| 5.3 | Head-up on, angle 10°, 30°, 60° | the dashboard shows when you look up past the angle | B, H | |
| 5.4 | Dominant hand left, then right | the touchpad roles follow (note what changes) | B, H | |
| 5.5 | Change brightness, disconnect, reconnect | the setting is applied again on connect | B | |

## Phase 6: gestures matrix

Context matters: test each row in the **menu**, in **Even AI**, and in **Teleprompt**. Console > Input shows what
the phone heard. "Configure only" cells: the glasses act, the phone may never hear of it; that is expected, not a
failure. Tap-then-long-press is fixed to the menu in this version.

| Source | Gesture | Setting in this build | Expect (firmware) | Phone hears (Console > Input) | Result menu / AI / Teleprompt |
|---|---|---|---|---|---|
| Left temple | single tap | fixed | select | yes (click) | |
| Left temple | double tap | fixed | return, wake display | yes (double click) | |
| Left temple | triple tap | fixed | firmware default | no | |
| Left temple | long press | configurable (one temple at a time) | the action you set (default: Even AI) | maybe (unverified) | |
| Left temple | tap, then long press | fixed | menu | no | |
| Left temple | press & hold left | fixed | firmware default | maybe | |
| Left temple | swipe forward / back | firmware | scroll | yes on a phone-drawn page | |
| Right temple | single tap | fixed | select | yes | |
| Right temple | double tap | fixed | return, wake display | yes | |
| Right temple | triple tap | fixed | firmware default | no | |
| Right temple | long press | configurable (one temple at a time) | the action you set | maybe | |
| Right temple | tap, then long press | fixed | menu | no | |
| Right temple | press & hold right | fixed | firmware default | maybe | |
| Right temple | swipe forward / back | firmware | scroll | yes on a phone-drawn page | |
| R1 ring | single tap | fixed | select | yes | |
| R1 ring | double tap | fixed | return | yes | |
| R1 ring | triple tap | fixed | firmware default | no | |
| R1 ring | long press | configurable | the action you set | maybe | |
| R1 ring | tap, then long press | fixed | menu | no | |
| R1 ring | swipe | firmware | scroll the menu | yes on a phone-drawn page | |

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 6.1 | Set right temple long press = QuickList and ring long press = Quick note, Apply | each opens its app | S (shortcut matrix), B, H | |
| 6.2 | Set left temple long press = Even AI | the right temple's long press goes back to Default by itself (only one temple carries a shortcut); Apply: left opens Even AI, right does the firmware default | S, B | |
| 6.3 | Pick Default on every long press, Apply | long presses go back to their firmware defaults | B | |
| 6.4 | Look at a fixed cell (single or double tap) | it shows its function and has no picker | S | |

For every "no" or "maybe" that turns out different, write what you saw: these rows come from the app strings,
not from a capture.

## Phase 7: wear detection

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 7.1 | Wear detection on; take the glasses off, wait 10 s | Home shows "not worn"; the display goes off | T, S, B, H | |
| 7.2 | Put them on | Home shows "worn" within a few seconds | T, B | |
| 7.3 | Wear detection off; take them off | the display stays on (note whether Home still changes) | B | |

## Phase 8: Even AI

Needs speech to text and a language model on Providers (or a lapin agent). Test each provider first with its Test
button.

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 8.1 | Long press (Even AI shortcut), ask "What is the capital of Portugal?" | listening shown, your words as captions, then the answer streams on the glasses within ~5 s | T, B, L, H | |
| 8.2 | A question with a long answer ("Explain how a bicycle gear works") | the whole answer arrives, readable, paged; nothing cut mid-word | P, B | |
| 8.3 | Say "Hey Even" (if enabled), then a question | same as 8.1 | T, B | |
| 8.4 | Spoken replies on (TTS provider), ask again | the answer is also spoken on the phone or desktop | B | |
| 8.5 | Even AI back-end = lapin, ask | lapin answers; a lapin voice plays if "play replies" is on | B, L | |
| 8.6 | Stop the lapin server, ask | the fallback back-end answers; the app says lapin is unreachable | T, B | |
| 8.7 | Card "value": "Set the brightness to 50 %" | a confirmation card; yes changes the brightness | P, B, H | |
| 8.8 | Card "item list": "Add milk to my list", "What's on my calendar today?" | a list card; the item lands in QuickList | P, B | |
| 8.9 | Card "feature": "Start translate" | Translate starts (or a card asks) | P, B | |
| 8.10 | Card "action": answer "no" once; once let it time out | no closes it; a timeout does nothing (counts as no answer) | T, B | |
| 8.11 | History: open Even AI's history on the glasses, page back | past questions listed, newest first; pages load | P, B, H | |
| 8.12 | Wait without speaking after opening Even AI | it closes by itself after ~30 s | T, B | |
| 8.13 | Phone: Home > Even AI question, typed | the answer on the phone (and history saved, if on) | S, B | |
| 8.14 | Provider unreachable (wrong URL), ask | a plain error on the glasses and the phone, no hang | T, S, B | |

## Phase 9: Conversate (rules and Laya)

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 9.1 | Apps > Conversate: a prep note, then start from the glasses menu | captions of the conversation on the glasses | T, P, B, L | |
| 9.2 | Decision model = rules; have someone ask you a question you prepared | a cue card with the prepared answer (and its source) | T, P, B | |
| 9.3 | Decision model = Laya, same | a cue decided by Laya; nothing when Laya is unsure | T, B | |
| 9.4 | Laya server down | cues fall back to the rules; the app says so | B | |
| 9.5 | Say an action item ("I'll send the report tomorrow"), end the session | a closing card; the item in QuickList | P, B | |
| 9.6 | Apps > Conversate > past sessions | the session listed with its summary | S | |

## Phase 10: Translate

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 10.1 | Source auto, target English; start from the glasses menu; speak French or have someone speak | two lines: original and translation, within ~3 s | T, P, B, L | |
| 10.2 | "Show original" off | translation only | P | |
| 10.3 | Run 10 min | no growing delay; no disconnect | T, B | |

## Phase 11: Transcribe to a note

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 11.1 | Apps > Transcribe: "Save each transcript to Notes" on; start from the glasses; speak 1 min; stop | captions while speaking; a note with the transcript in your notes back-end | T, P, B | |
| 11.2 | Notes back-end unreachable, repeat | the transcript is kept under Notes > "Not synced"; "Send again" works once it is back | S, B | |

## Phase 12: Teleprompt (three modes)

Apps > Teleprompt: import or write a script of a few paragraphs, "Show on the glasses".

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 12.1 | Mode manual: scroll with taps or swipes | the text moves one step per gesture | P, B, H | |
| 12.2 | Mode auto, 140 words per minute | it scrolls by itself at a readable pace; a tap pauses (note) | T, B | |
| 12.3 | Mode AI follow: read the script aloud, skip a sentence | it follows your voice and catches up after the skip | T, B, L | |
| 12.4 | "Stop on glasses" | the glasses leave Teleprompt | B | |

## Phase 13: Navigate

Phone GPS (allow Location). Walk a short route with two turns.

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 13.1 | App = own: search a place nearby, start a walking trip | route found; next turn and distance on the glasses | S, P, B | |
| 13.2 | Walk it | turn arrows on time; distance counts down; mini map shown | T, P, B, H | |
| 13.3 | Leave the route by 50 m | a new route within ~10 s | T, B | |
| 13.4 | Arrive | arrival shown, the trip ends | B | |
| 13.5 | App = OsmAnd (installed): start navigation in OsmAnd | its guidance mirrored on the glasses | T, P, B, L | |
| 13.6 | App = CoMaps (installed, notification access on): start navigation in CoMaps | its guidance mirrored on the glasses | T, P, B, L | |
| 13.7 | Phone screen off during a trip | guidance continues | T, B | |

## Phase 14: QuickList (both back-ends)

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 14.1 | Back-end CalDAV (account on Providers): add two tasks on the server | both on the glasses' QuickList | P, B | |
| 14.2 | Tick one on the glasses | done on the server within a minute | T, B | |
| 14.3 | Back-end Android task app (OpenTasks or Tasks.org, allow its permission) | its list on the glasses; ticks go back to it | P, B | |
| 14.4 | Back-end local: add from the phone | on the glasses | P | |

## Phase 15: Notes (back-ends)

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 15.1 | Back-end local: write a note on the phone | listed on the glasses; pages open | P, B | |
| 15.2 | Back-end CalDAV journal: note on the server | listed on the glasses | P, B | |
| 15.3 | Desktop, back-end Markdown folder | the folder's notes listed | P, B | |
| 15.4 | Voice note from the glasses, save | the note in the back-end with your words | T, B, L | |
| 15.5 | Server unreachable, save a voice note | it waits under "Not synced"; sent again automatically when the server is back | S, B | |
| 15.6 | Edit the same note on the server and the phone | a conflict shown with both texts, nothing merged | S | |

## Phase 16: Terminal (even-terminal)

On a computer: `even-terminal` (port 3456 by default), then its pairing link into Apps > Terminal.

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 16.1 | Paste the pairing link | the server name and its sessions on the Terminal screen | S, B | |
| 16.2 | Open Terminal on the glasses | the sessions listed; one opens with its latest output | P, B, H | |
| 16.3 | Start an agent task that asks for a permission | the question on the glasses; answering there unblocks the agent | T, P, B | |
| 16.4 | Stop the server for 1 min | the glasses say it is unreachable; it reconnects by itself | T, B | |

## Phase 17: Health

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 17.1 | Wear the ring 30 min, Glasses > Health | heart rate, SpO2, temperature, HRV with plausible values | S, B, H | |
| 17.2 | Compare with the official app (another day) | similar values; note any 10x or unit difference | S | |
| 17.3 | Ring battery | the same level as the official app showed | S | |

## Phase 18: firmware screen (rehearsal only, nothing is flashed)

Real updates are switched off in this build. Do **not** try to get around that.

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 18.1 | Glasses > Firmware | versions of both lenses and the ring; safety checks listed (battery, same release, link quality) | S | |
| 18.2 | Run the rehearsal on the simulator (desktop: import a package first) | a full update on a simulated G2 and R1; the real glasses untouched | S, B | |
| 18.3 | Try the real update | refused with the plain reason (real updates are off); nothing sent | S, H (no OTA frames) | |

## Phase 19: plugins demo ("Pong input test")

The demo is a small Pong court (128x60 pixels, one image chunk) with a status line: clock, score, frames a
second, battery. Swipe on the temple (or the ring) moves the paddle, tap pauses, double tap quits.

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 19.1 | Phone: Apps > Plugins > "Pong input test" > Start | the court and the status line appear on the glasses | P, B, H | |
| 19.2 | Leave it running 1 min | the ball moves smoothly; write down the frames a second the Plugins screen shows (aim: 2 or more) | S, T, B | |
| 19.3 | Swipe up and down, then tap, then tap again | the paddle follows the swipes; a tap pauses and the next one resumes | B, H | |
| 19.4 | Double tap | the page closes; the Plugins screen says it was closed on the glasses | S, B | |
| 19.5 | Glasses menu: open "Pong input test" there | it starts the same way (the entry is listed after the built-in apps) | P, B, H | |
| 19.6 | While it runs, walk out of range for 20 s and come back | the court is drawn again after the reconnect | T, B | |

## Phase 20: themes and desktop parity

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 20.1 | Settings > Appearance: Dot matrix, Even-style, Material, light and dark, while connected | every screen readable; the link stays (Console > Metrics: no reconnect) | S, B | |
| 20.2 | Export the configuration on the phone, import it on the desktop | the same providers and app settings (keys re-entered) | S | |
| 20.3 | Desktop: phases 2, 3, 5 again | as on the phone | as above | |
| 20.4 | Export a debug bundle, open the zip | README.txt, report.json, logs.txt, link-metrics.jsonl (the phone also adds config.toml); no password, token or key in any file | B | |

## Phase 21: background running and plain HTTP (D50-D55)

Phone, except 21.6. Before: the first-run step or Devices > Background connection says "Glasses: allowed" (note on the
sheet if you used the battery fallback instead). `adb shell dumpsys companiondevice` lists the association(s)
(look for the right lens's address and whether it is observed); attach its output.

| # | Do | Expect | Capture | Result |
|---|---|---|---|---|
| 21.1 | Lock the phone for 30 min with the glasses on, then send yourself a message from an allowed app | it shows on the glasses; Console: no stop of the link service | B, H | |
| 21.2 | Reboot the phone, do not open the app, glasses on | within a few minutes the link notification is back and a test message arrives (log: "background: ... link service started") | B | |
| 21.3 | Walk out of range (or put the glasses in the case) for 5 min, then come back | the glasses reconnect by themselves; notifications arrive again | B, H | |
| 21.4 | Devices > Forget ring, then `dumpsys companiondevice` | the ring's association is gone; the glasses' stays | B | |
| 21.5 | A provider on `http://<lan host>`: Test before saving, tap "Allow plain HTTP", test again | first refused with the Allow button, then the test reaches the server; Settings > Network lists the host | S | |
| 21.6 | Desktop: Settings > Export, open config.toml in the zip; on the phone, the debug bundle's config.toml | the export has none of your ICS or feed links; the debug bundle shows them as `https://host/<redacted>` only (D55) | B | |

---

## Appendix: what to watch

Everything below is a named constant or rule in the code that has **never been checked on hardware**
(docs/status.md, "Unverified on hardware"). When something above fails, look here first: a wrong value here is
the most likely cause, and naming it in the result saves a capture.

### Link engine, init, recovery (P1)
- Probe and heartbeat kinds; revive step lists; watchdog of 6 bad ticks x 3 s; 3 s probe timeout; 10 s recovery
  limit; 2 s host-stall tolerance; 2 init retries (I15).
- Left lens answering auth and time sync; the time sync used as the native probe (I19); DEVICE_INFO reply echo.
- Wire omits zero fields, so v1's explicit zeros are not on the wire; msgId 0 never used (I17).
- Native mode keepalive every 5 s, unacked (I31).
- Port calls wait 5 s for the glasses' reply.

### Notifications and file service
- File names and flag byte of the file service; the file service only on the right lens; 5 s late-ack window
  after a timed-out file phase (I21).

### Desktop (BlueZ)
- InterfacesAdded signal source; MTU property (BlueZ 5.62 or later); 512 B long writes; fd close.
- PrepareForSleep signal mapping in dbus-java; 3 s disconnect budget before suspend; fd passing through
  junixsocket; BlueZ connecting three LE devices at once.

### Android link
- GATT status 4 read as "not connected"; 5 s operation and 10 s discovery timeouts; 2M PHY; priority and PHY
  outside the operation queue; app labels under package visibility.
- Android keeping a pending autoConnect forever; 15 s hand-off wake lock after the last link drops and 60 s when a
  pending autoConnect completes (I57); 2 min reconnect wake lock (I32).
- Address type (unverified, release review): the app never bonds and stores only the addresses. A link dials the
  device a scan saw since the app started (it carries the public/random type); otherwise it dials by address,
  which Android 13+ takes for a public address, and the log says "dialling by address only". If the lenses or
  the ring use random addresses (the captured 02:00:... and C2:00:... could be), a reconnect with no scan since
  the app started may never complete once the Bluetooth stack restarted: 1.7 right after 1.6's force-stop, or
  after a phone reboot. If 1.7 fails: note it with the log line; then, while the glasses are still not
  connected, Devices > "Check with a scan" (it must list them), Bluetooth off and on once more, and note whether
  they reconnect this time. The lasting fix (store the address type, or scan before such a
  reconnect) is pending the architect.
- The microphone and location foreground-service types started from the background.
- MediaStore keeping `.jsonl` exports; the 10 MB link-metrics cap.

### Dashboard, menu, settings
- Dominant hand 0/1; darkPrice as previous close; clear-all command value and its answer; stock clear; total news
  slots; news re-request answer; menu re-sent on revive; silent-mode and wear reports.
- Brightness and head-up sent as one oneof member per message, switch first then value (I10); device-info
  brightness field; 0-100 brightness, 0-60° head-up.
- Pairing by the shared `XX` of `Even G2_XX_L_…` (two pairs with the same XX in range would merge); ring found by
  "R1" in its name only.

### Ring (R1)
- Timing: 3 s session timeout, 30 s held retry, 30 min sync, 30 s connect window, 5-60 s back-off, MTU 247, the R1
  idle timeout; advertised name and services.
- Data: HRV records 7 bytes wide, "local midnight", temperature in °C and HRV units, all-zero buckets dropped,
  sleep header, requesting metric 6, the answer's status ack with sequence echo, the R1 sleeping while connected,
  a held ring not advertising.
- Registration on 80-20 cmd 6 (vs 0x91), its ack, ring MAC little-endian in RING_CONNECT_INFO (I20).

### Input and wear
- Default long press opens Even AI; the 2.4.1 Even AI trigger fields; press & hold as a held long press; which
  gestures stock firmware forwards (only taps are relied on); "None" meaning the firmware default.
- Whether the wear-detection setting stops wear reports; the onboarding wear event.

### Even AI and audio
- The mic reply (cmd 15) and AudioStat 14; native Even AI streaming without arming; 500 ms re-arm gap; 2 s
  fallback grace.
- Reply limits: 512 B per packet, 150 ms apart; REPLY append semantics; history paging; 3 s heartbeat; 30 s auto
  exit.
- Every lapin timing. SKILL cards: each text cut to 128 B, at most 10 entries, the card within 512 B (I69).

### Conversate, Translate, Transcribe, Teleprompt, Notes, QuickList
- Every P5 wire mapping read from the 2.4.1 schema: notes app on SID 18, Conversate 2.4.1 card tags, Transcribe
  on SID 10.
- Heartbeats: Conversate 5 s, Translate 4 s. Text caps: Conversate 480 B, notes 30 x 6 pages.
- Dwell-time thresholds (Conversate feedback).

### Navigate
- Map sizes and fragments, the 120 x 120 4-bit mini map, road-sign numbering (`[navigation] sign_offset` shifts
  it), error 66 retries, 5 s heartbeat.
- OsmAnd AIDL transaction ids; the CoMaps notification layout and icon fingerprints.

### Terminal
- The whole mapping is inferred: 5 s heartbeat, 512 B items, option id = index + 1, 45 s dead stream, 1-60 s
  back-off, new-session order.

### Firmware (P7, rehearsal only)
- Battery rule on the reported (right-lens) level, 50 % or charging; same release compared on three version
  parts; link quality = no recovery, missed tick or failed write in 2 min and median ack 1 s or less (D47).
- The OTA byte layout is a placeholder until a real update is captured (C16): this is why real updates are off.
- Even's update check with our own request context (I90): whether Even's server accepts it.
