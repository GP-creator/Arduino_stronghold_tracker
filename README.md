# Stronghold Tracker

A Minecraft stronghold-triangulation device with a physical readout. A **Fabric mod** watches
your eye-of-ender throws, triangulates the stronghold, and streams the result over USB serial to
an **Arduino Uno** that shows a direction arrow + distance on an LCD1602 and signals
closer/farther with two LEDs.

- **Mod:** Minecraft Java Edition **26.1.2** (Fabric), Java 25.
- **Firmware:** Arduino Uno R3, single sketch, only the built-in `LiquidCrystal` library.

---

## How it works

1. The mod listens for eye-of-ender entities via `ServerEntityEvents.ENTITY_LOAD`.
2. An eye doesn't expose its thrower, so the nearest player (within 8 blocks) is taken as the owner.
3. The eye's velocity is still zero when the entity loads, so the mod reads the eye's private
   `target` field (exposed with an access widener). `normalize(target.xz − player.xz)` is the exact
   horizontal bearing to the stronghold.
4. Two throws from different positions give two rays; their 2D intersection is the stronghold.
5. At 5 Hz, a background thread sends one line over serial:

   ```
   S,<state>,<target_x>,<target_z>,<player_x>,<player_z>,<player_yaw>\n
   ```
   - `state` ∈ `IDLE | ONE | LOCKED | ERROR`
   - coordinates are signed integers; `target_*` is `0` unless `LOCKED`
   - `player_yaw` is a float with one decimal, raw Minecraft yaw (0 = south, 90 = west, 180 = north, 270 = east)
   - 9600 baud, 8N1, no flow control

6. The Arduino parses each line, buckets the relative bearing into 8 octant arrows, shows distance,
   and uses a 3-sample (1 Hz) distance history to light green (approaching) or red (receding).

### Throw state machine
- 1st throw → `ONE`
- 2nd throw → `LOCKED` (intersection found) or `ERROR` (rays parallel, or intersection behind a throw)
- 3rd throw → resets; becomes the new 1st throw

---

## Hardware / pin assignments

| Component | Connection |
|---|---|
| LCD1602 RS | Arduino **D12** |
| LCD1602 E | Arduino **D11** |
| LCD1602 D4 | Arduino **D5** |
| LCD1602 D5 | Arduino **D4** |
| LCD1602 D6 | Arduino **D3** |
| LCD1602 D7 | Arduino **D2** |
| LCD1602 V0 (contrast) | 10 kΩ pot |
| LCD1602 backlight | via 220 Ω resistor |
| Green LED (+220 Ω) | Arduino **D8** |
| Red LED (+220 Ω) | Arduino **D9** |

LCD runs in 4-bit mode. In code: `LiquidCrystal lcd(12, 11, 5, 4, 3, 2);`

---

## Repository layout

```
Arduino_Sh_tracker/
  mod/        Fabric mod (Gradle project)
  arduino/    Arduino sketch
  README.md
```

---

## Building & installing the mod

**Requirements:** JDK 25 (`java --version` should report 25). The Gradle wrapper handles Gradle/Loom.

From `mod/`:

```powershell
.\gradlew.bat build
```

The first build downloads Minecraft 26.1.2 sources and dependencies (10+ minutes — don't interrupt).
Output: `mod\build\libs\stronghold_tracker-1.0.0.jar` (jSerialComm is bundled inside via Jar-in-Jar).

### Running it

**Option A — dev launch (easiest for iteration):**
```powershell
.\gradlew.bat runClient
```
Loom auto-provides Fabric API (and Mod Menu, for the Mods button) on the classpath.

**Option B — Minecraft Launcher:** install **Fabric Loader for 26.1.2** (Fabric installer), then place these in
`%appdata%\.minecraft\mods\`:
- `stronghold_tracker-1.0.0.jar` (this mod)
- `fabric-api-0.149.1+26.1.2.jar`
- *(optional)* `modmenu-18.0.0-beta.1.jar` for the Mods button

After a rebuild, recopy the jar:
```powershell
Copy-Item .\build\libs\stronghold_tracker-1.0.0.jar "$env:APPDATA\.minecraft\mods\" -Force
```

### Toolchain versions

| Item | Version |
|---|---|
| Minecraft | 26.1.2 |
| Fabric Loom plugin | `net.fabricmc.fabric-loom` 1.16-SNAPSHOT |
| Fabric Loader | 0.19.2 |
| Fabric API | 0.149.1+26.1.2 |
| Java | 25 |
| jSerialComm | 2.11.4 (bundled) |

> Note: 26.1+ is **unobfuscated** (Mojang mappings, no Yarn). The build uses the non-remapping
> `net.fabricmc.fabric-loom` plugin, plain `implementation`/`include` (no `mod*` configs), a plain
> `jar` task (no `remapJar`), and an access widener in the `official` namespace.

---

## Config

Auto-created on first launch at `%appdata%\.minecraft\config\stronghold_tracker.json`:

```json
{
  "serialPort": "COM5"
}
```

Edit `serialPort` to match your Arduino's port and relaunch.

---

## Flashing the Arduino

1. **Close Minecraft** — a serial port can be held by only one process, and the upload needs the port.
2. Arduino IDE → open `arduino/stronghold_tracker/stronghold_tracker.ino`.
3. Board: **Arduino Uno**; Port: **COM5** (or your port).
4. **Verify**, then **Upload**. Only the built-in `LiquidCrystal` library is required.
5. **Close the Serial Monitor** before launching Minecraft (it would hold the port and block the mod).

On boot the LCD shows the IDLE screen until it receives data.

---

## Using it

1. Launch Minecraft (mod opens the serial port — check the log for `opened serial port`).
2. Throw an eye of ender. The LCD shows `Throw eye 2/2`.
3. Walk **sideways 30–80 blocks** (so the two throw rays aren't parallel) and throw a second eye.
4. LCD shows `Stronghold` + an arrow and distance. Walk the way the arrow points.
5. LEDs (after ~3 s of LOCKED): **green** = getting closer, **red** = getting farther, both off = not moving.

Eyes of ender only point to strongholds in the **Overworld**.

---

## Troubleshooting

**Serial port not found / "could not open serial port".**
- Check `serialPort` in the config matches the Arduino's port (Device Manager → Ports).
- Make sure nothing else holds the port: close the Arduino IDE **Serial Monitor**; you can't flash while Minecraft is running, and the mod can't open the port while the Serial Monitor is.
- The mod logs `opened serial port 'COMx' ... sending at 5 Hz` on success.

**Eye throw not detected (no `throw 1 by ...` in the log).**
- Confirm the mod loaded: it appears in the Mods menu and logs `[stronghold_tracker] initialized`.
- Throw in the **Overworld** (eyes don't signal in the Nether/End).
- If you see `no player within 8 blocks`, the thrower couldn't be matched — throw it yourself rather than via dispenser/command.

**Wrong or no intersection.**
- `ERROR` / `Bad throws`: the two rays were parallel or the crossing was behind a throw. Walk
  **perpendicular** to the eye's direction between throws for a clean crossing.
- Verify accuracy with `/locate structure minecraft:stronghold` — the locked target should land
  within ~50 blocks of the reported coordinates.

**Arrow points the wrong way (consistently rotated or mirrored).**
- Bearing math lives in `arduino/stronghold_tracker/stronghold_tracker.ino`:
  - `targetBearing()` — the `atan2(-dx, dz)` sign convention.
  - `arrowForLocked()` — the relative-bearing → octant index mapping.
- A consistent 45°/90° rotation means the octant offset is off; a left/right mirror means the
  relative-bearing sign is flipped. Adjust there and re-flash.

**LEDs not changing.**
- They need **3 one-second samples** after `LOCKED` (~3 s) before lighting.
- Both off if you're standing still (distance unchanged) or in any non-`LOCKED` state.
- Otherwise check the LED wiring on D8 (green) / D9 (red).

**LCD blank or showing solid blocks.**
- Contrast — adjust the 10 kΩ pot on V0. (Not a software issue.)
- Garbled arrow glyph: the 5×8 bitmaps are at the top of the `.ino` (`GLYPH_*`).
