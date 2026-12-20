# Contributing to Open OBD2

Thanks for helping make car diagnostics free and open for everyone!

## Ways to help

- Report bugs with your phone model, Android version, adapter model and car.
- Test on real cars and adapters and share results (raw Terminal output helps a lot).
- Add or improve **vehicle profiles**.
- Improve the offline DTC dictionary.
- Write code for the roadmap features.

## Development setup

1. Install JDK 17 and Android Studio (or the Android SDK command-line tools with platform 35).
2. `./gradlew test` runs all unit tests.
3. `./gradlew :app:assembleDebug` builds the APK.
4. Use the **Mock Simulator** on the Connect tab to try changes without a car.

## Adding a vehicle profile

1. Copy an existing file in `profiles/`, for example `profiles/mazda-3-bm-2015.json`.
2. Name the new file `<id>.json` where `id` is lowercase-kebab-case, e.g. `ford-fiesta-mk7-2013.json`, and set the same `id` inside the file.
3. Fill in:
   - `make`, `model`, `generation`, `years`, `platform`, `engines`
   - `buses`: name, speed, OBD pins, and whether a basic ELM327 can reach it
   - `warnings`: things like security gateways
   - `ecus`: module id/name, bus, request/response CAN IDs, and custom PIDs
   - Custom PIDs: `command` (hex, e.g. `22F40C`), `formula` over bytes `A`, `B`, `C`... (e.g. `((A * 256) + B) / 4`), `unit`. Mark unverified PIDs with `"experimental": true`.
4. Validate: `./gradlew :core:vehicle-profiles:test` parses and checks every profile.
5. Open a pull request and say how you verified the information (tested on a car, service manual, forum source...).

Please only add information you are allowed to share. Do not copy proprietary diagnostic databases.

## Pull requests

- Keep changes focused and add or update unit tests where it makes sense.
- Make sure CI is green (unit tests and the debug APK build).
- By contributing you agree that your contribution is licensed under GPL-3.0.
