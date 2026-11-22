# Plugins

Our own glasses apps, drawn by the phone on an EvenHub page (PLAN §5 P8, D36). They are compiled into the app;
there is no runtime loading and no Even Hub app bridge (D42). **The API is unstable until the architect accepts
its shape (D6).**

## Pieces

| Piece | Module | Role |
|---|---|---|
| `GlassesPlugin` | `:core:features` `plugins/` | One plugin: `id`, `name`, `icon`, `requires` (ports), `page` (containers) and `run(surface, context)` |
| `PluginRegistry` | same | The compile-time list (`PluginRegistry.builtIn()`); gives each plugin a glasses-menu token |
| `PluginHost` | same | Runs one plugin at a time on one pair of glasses; one host per glasses session |
| `PluginContext` | same | All a running plugin may use: clock, UTC offset, monotonic time, providers, its own storage, input, glasses status, frames, log |
| `FrameScheduler` | `:core:device` `surface/` | Keeps the newest update per container, sends one at a time, measures frames a second |
| `EvenHubSurface` | `:device:g2` `surface/` | The G2 page: text, list and image containers; 4-bit BMP images in chunks of at most 4096 bytes, each waiting for its ack |
| `LivePlugins` / `PluginsScreen` | `:ui` `plugins/` | Apps > Plugins: list, start, stop, measured frame rate |

## Adding a plugin

1. Implement `GlassesPlugin` in `core/features/.../plugins/<name>/`. The `id` is lower-case letters, digits, `-`
   or `_`, and must never change: it scopes the plugin's storage.
2. Describe the page with `Container.Text`, `Container.ListBox` and `Container.Image`. The G2 rules are checked
   before anything is sent (`HubPageRules`): at most 12 containers, 4 images of at most 288x144 pixels, names of
   1 to 16 characters. A page that breaks them is refused with a plain reason.
3. In `run`, draw through `context.frames.text(id, …)` and `context.frames.image(id, gray4)`, read
   `context.input` (it ends with `SystemExit` when the glasses close the page) and return when done.
4. Add it to `PluginRegistry.builtIn()`. Both apps pick it up: the glasses menu lists it after the built-in apps,
   and Apps > Plugins shows it.

## How the host runs a plugin

- A plugin starts from the phone (Apps > Plugins > Start) or from its glasses-menu entry. Starting one stops the
  one that runs: the G2 has a single phone-drawn page.
- The host opens the page with the plugin's token, runs the frame scheduler, relays the page's input and closes
  the page when the plugin returns, is stopped, fails or the glasses close the page (one second's grace).
- After a reconnect the page is laid out again with its latest texts and images.
- While firmware is being written (or rehearsed on the simulator, D47) the running plugin is stopped and a start is
  refused with a plain reason. Nothing restarts by itself.
- An exception ends the plugin and is shown on the Plugins screen; the host never restarts it.

## Limits and open points

- Frame rate: a full 288x144 image is six chunks and takes about 2 s per frame on the simulator (each chunk is
  18 packets plus its ack). 2 frames a second holds only for an image of one chunk or less, like the demo's
  128x60 court. Pending the architect (status.md P8).
- Tokens 10500-10539 and the menu icon number are unverified on hardware.
- Plugin storage is in memory only (lost when the app stops).

## Demo: "Pong input test"

`plugins/demo/PongPlugin.kt`: a 128x60 court (one chunk) and a status line (clock, score, frames a second,
battery). Swipe moves the paddle, tap pauses, double tap quits. Hardware test: docs/hw-test.md phase 19.
