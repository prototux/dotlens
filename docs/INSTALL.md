# Installing DotLens for the first hardware test

This guide gets the phone app, the desktop app and the `dotlens` tool onto your devices, pairs a reset G2 and R1,
and sets up your own servers. The test itself is in [hw-test.md](hw-test.md).

What this build is: a **debug build**, version 0.1.0, tested on the simulator, with one
short run on a real G2 so far and none on a G1. Real firmware updates are switched off in the code; the Firmware screen can only rehearse on the
simulator. Even's cloud is off and stays off unless you turn it on.

## 1. Build the test kit

On the build machine, from the repository root:

```bash
scripts/build-test-kit.sh            # APK, desktop app and the dotlens CLI; or --apk / --desktop / --cli
```

Each Gradle task runs alone and the Gradle daemons are stopped after each one. The Android and Compose builds
need several GB of memory: the script caps each task with a `systemd-run --user` scope (`MEM_MAX`, default `5G`)
when it can, or with your own job queue if you point `HEAVY` at one, and otherwise runs it directly. The result is in `dist/`:

| File | What |
|---|---|
| `dotlens-<version>-<hash>-debug.apk` | the Android app (arm64 and x86_64 phones, Android 12 or later) |
| `dotlens-desktop-<version>-<hash>-linux-<arch>.tar.gz` | the desktop app with its own Java runtime |
| `dotlens-cli-<version>-<hash>.tar.gz` | the `dotlens` command-line tool (`dotlens hwcheck`, `dotlens ask`, the simulator demos); needs Java 17 or later |
| `SHA256SUMS` | checksums of the above |

`<hash>` is the git commit; it ends in `-dirty` when the build had uncommitted changes. Write it on the test
sheet: every result belongs to one build.

## 2. Install on the phone

You need Android 12 (API 31) or later.

**With adb** (USB debugging on: Settings > About phone > tap "Build number" seven times, then Settings > System >
Developer options > USB debugging):

```bash
adb devices                                         # the phone must show as "device"
adb install -r dist/dotlens-*-debug.apk             # -r keeps the app's data on an update
```

**Without adb**: copy the APK to the phone (USB file transfer, a cloud folder, e-mail), open it in the Files app
and allow "Install unknown apps" for that app when Android asks. Android 13 and later then greys out the
Notification access switch ("Restricted setting"): Settings > Apps > DotLens > menu (three dots) > **Allow
restricted settings**, then turn Notification access on again. An adb install does not need this.

The app's data is not in Android's backup or in a phone-to-phone transfer (settings, pairing, history, notes):
on a new phone, install again and use the config export (desktop) or set it up again.

**Coming from NothingEven** (the codename of earlier builds, decision D59): DotLens has a new application id
(`net.prototux.dotlens`), so Android installs it as a new app beside the old one and nothing carries over.
No migration is possible: uninstall NothingEven (`adb uninstall net.prototux.nothingeven`, or Settings > Apps),
install DotLens, re-enter your settings and keys, and pair the glasses and the ring again. On the desktop,
settings move by themselves (section 3), and a config bundle exported there (Settings > Export) can be imported
again with Settings > Import; API keys, tokens and private calendar or feed links are not in the bundle.

If Android says the package conflicts with an existing one, a build signed with another debug key is
installed: uninstall it first (`adb uninstall net.prototux.dotlens`), which deletes its settings and history.

Background running (D50): the first run (and Devices > Background connection) asks Android to associate the
glasses, then the ring, with the app ("Allow background connection"; Android's own dialog, one per device, with
Bluetooth and Location on). That lets the app run and start its link service in the background, exempts it from
battery optimisation, and brings the link back after a reboot or when the glasses come back in range, without
opening the app. If you decline or the phone has no companion setup, the step offers **Allow unrestricted
battery** instead (the same as Settings > Apps > DotLens > Battery > Unrestricted); then, after a reboot,
open the app once. Note on the test sheet which one you used.

## 3. Run the desktop app (optional)

Linux with BlueZ 5.62 or later (`bluetoothd` running, adapter powered on). Desktop secrets go to the Secret
Service (GNOME Keyring, KWallet); without one, the app asks for a passphrase on the terminal it was started
from.

```bash
mkdir -p ~/opt && tar -C ~/opt -xzf dist/dotlens-desktop-*.tar.gz
~/opt/dotlens/bin/dotlens    # add --sim for the built-in simulator, --verbose for the driver log
```

Run it from this folder, not with `./gradlew :app:desktop:run`: a long session must not sit under a Gradle
daemon. Its files: settings in `~/.config/dotlens/config.toml`, pairing and database in
`~/.local/share/dotlens/`, window state in `~/.local/state/dotlens/`. The first start after the rename (D59)
moves the old `nothingeven` folders there (only when the `dotlens` ones do not exist yet; the app log says what
moved), and keyring entries move the first time each one is read.

The phone and the desktop cannot hold the glasses at the same time: each lens talks to one device. Use one at a
time, and turn Bluetooth off (or quit the app) on the other.

**The `dotlens` tool**:

```bash
tar -C ~/opt -xzf dist/dotlens-cli-*.tar.gz
~/opt/dotlens/bin/dotlens hwcheck --help
```

`ne`, the tool's name before the rename, is still installed beside it as an alias.

## 4. Before pairing: free the glasses and the ring

1. On the phone that had the official Even Realities app: Settings > Apps > Even > **Force stop**. Better: turn
   that phone's Bluetooth off, or uninstall the app, for the duration of the test. Each lens and the ring serve
   one device at a time; a running official app takes them back.
2. Turn off auto-update in the official app first if you keep it, so it does not update the firmware between
   test days.
3. **Reset the glasses** as Even's help describes, so no other phone holds them. DotLens pairs and signs
   in a reset pair by itself (decision D12). It never creates an Android or BlueZ bond: do not pair the glasses
   in the system Bluetooth settings.
4. **Reset the ring** if it was paired with another phone, then wake it by moving it.
5. Charge both, take the glasses out of the case, keep them within 2 m.

## 5. First run on the phone

Open DotLens. The first-run flow has seven steps; each can be skipped and run again later from
Settings > Run setup again.

1. **Pick a look**: Dot matrix (Nothing-inspired), Even-style or Material. Only the look changes; you can switch any time.
2. **What the app needs**: each permission with its reason. Required: Nearby devices (Bluetooth). Asked when
   used: Microphone (Even AI, Conversate, Translate, Transcribe, Notes), Notifications (the app's own status),
   Calendar (dashboard events from the phone calendar), Location (Navigate on the phone's GPS), Notification
   access (forwarding notifications, CoMaps guidance: a system settings page opens), Tasks (OpenTasks or
   Tasks.org, for QuickList). A feature whose permission is missing stays off until you allow it.
3. **Pair your glasses**: scan, then pick "Even G2 · XX". Both lenses must show (left and right). They connect
   by themselves from then on.
4. **Pair your ring** (optional): scan, "Use as ring", then the app tells the glasses about it.
5. **Allow background connection**: "Allow background connection" opens Android's dialog for the glasses (keep
   them on and near the phone; it searches for up to 20 s), then the same for the ring. Declined or not found:
   "Ask again", or "Allow unrestricted battery" (see section 2).
6. **Even cloud stays off**: read and continue.
7. **Your own servers**: opens Providers (next section), or finish and do it later.

## 6. Providers: your own servers

Settings > Providers holds every server, model and key (decisions D41, D44, D46). App screens only choose which
provider they use and link back here. Each provider has a **Test** button: use it before the hardware test, so a
failure on the glasses is not a typo.

> **Plain `http://` and `ws://` (D51, D52).** The app allows plain HTTP only to hosts you chose: a URL you
> entered with `http://` (the field says "allowed (you entered http://)" once saved) or a host listed in
> Settings > **Network**. A field with a plain-HTTP address shows its state and an **Allow** or **Allowed —
> remove** action; a connection test refused for plain HTTP (before saving, say) offers **Allow plain HTTP to
> <host>**. Self-hosted HTTPS with your own CA works once the CA is installed on the phone (Settings > Security
> > Encryption & credentials > Install a certificate > CA certificate).

| Provider (kind) | Used by | What to enter |
|---|---|---|
| Speech to text: OpenAI-compatible | Even AI, Conversate, Translate, Transcribe, Notes | base URL (e.g. a faster-whisper or whisper.cpp server with the `/v1/audio/transcriptions` route), model, API key if any |
| Language model (LLM): OpenAI-compatible | Even AI, Conversate cues, LLM translation | base URL (`/v1/chat/completions`, streaming), model, key |
| Text to speech: OpenAI-compatible | spoken Even AI answers (optional) | base URL (`/v1/audio/speech`), model, voice |
| Assistant server: lapin agent | Even AI with `backend = lapin` | the lapin URL; the first connect asks you to approve this device on the lapin side |
| Conversate decision model: Laya (or Jev) | Conversate cue decisions | laya-serve URL; bind it to localhost behind TLS or set its API key |
| Translation: LibreTranslate or your LLM | Translate | URL (and key) |
| Web search: SearXNG or OpenSERP | Even AI's web answers | URL |
| Calendar: CalDAV, ICS feed or phone calendar | Dashboard calendar | for CalDAV pick a CalDAV account |
| CalDAV account | Calendar, Notes (journal), QuickList (tasks) | server URL, user name, password; entered once, chosen on each app screen |
| Terminal server: even-terminal | Terminal | the server URL and token; the Terminal screen also takes its pairing link |
| Stocks: Stocks proxy (self-hosted) | Dashboard stocks | the proxy URL (`server/stocks-proxy`, see its README), symbols on the Dashboard screen |
| Weather: Open-Meteo or OpenWeatherMap | Dashboard weather | none for Open-Meteo; a key for OpenWeatherMap; your city or coordinates |
| News: RSS feeds | Dashboard news | feed URLs |
| Place search: Nominatim | Navigate | URL (the public one works for light use) |
| Route planner: OSRM or Valhalla | Navigate | URL and profile |
| Map tiles | Navigate mini map | your raster tile server URL; empty uses OpenStreetMap's public tiles, rate-capped |
| Even account (firmware), if your build lists it | Firmware update check only | leave empty for this test (real updates are off) |

Then on each app screen pick the provider and the behaviour (languages, modes): Apps > Conversate, Translate,
Transcribe, Teleprompt, Navigate (own routing, OsmAnd or CoMaps), QuickList (local, CalDAV or an Android task
app), Notes (local, CalDAV journal; a Markdown folder on the desktop), Terminal.

Quick checks from the desktop before the test: `dotlens ask "What is 2 + 2?"` answers through the same Even AI
providers (it reads `~/.config/dotlens/config.toml` and the desktop secret store).

To move settings between phone and desktop: Settings > Configuration > Export, then Import on the other. API
keys are never exported; enter them again there.

## 7. Even cloud (only if you want it)

Off by default: while it is off, every Even Realities address is blocked inside the app, whatever a feature
asks for. You do not need it for this test. In this version no feature has an Even-cloud back-end yet (Even's
AI comes later, decision D16); the firmware update check is the only Even server the app knows, and it asks
for your agreement each time even with the switch off.

If you still want it: Settings > Even cloud > "Allow Even Realities' servers" > confirm "Allow Even cloud?",
then tick the features that may use it (each shows what it would send). Turning the master switch on alone
opens nothing. Turn it off again the same way; that never asks.

## 8. When something fails

- Export a debug bundle: Settings > Console > **Export debug bundle** (phone: saved to Downloads; desktop: you
  pick the file). It holds versions, the config without secrets, the recent log, unknown frames and link
  metrics.
- Pull it, with the app log and optionally the Bluetooth HCI log: `scripts/pull-debug.sh [--logcat] [--hci]`
  (steps in [hw-test.md](hw-test.md#capturing-a-failure)).
- On the desktop: `dotlens hwcheck` checks the link on its own and writes a report you can share.
