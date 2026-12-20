# Open OBD2

**Free, open-source, offline-first Android OBD2 scanner.** No ads, no paywall, no account, no cloud.

Most free OBD2 apps lock useful features behind subscriptions. Open OBD2 aims to give every feature away for free, keep everything on your phone, and let the community add support for specific cars through simple JSON **vehicle profiles**.

> Status: **Phase 1 (early development).** Standard OBD-II features work against the built-in simulator and ELM327 adapters. Manufacturer-specific diagnostics are planned for later phases.

## Features (Phase 1)

- **Connect** to:
  - the built-in **Mock Simulator** (try the app without an adapter or car)
  - **Bluetooth Classic** ELM327 adapters (paired devices, SPP)
  - **Bluetooth Low Energy (BLE)** ELM327 adapters (FFF0 / FFE0 / Nordic UART serial services)
  - **Wi-Fi** ELM327 adapters (TCP, default `192.168.0.10:35000`)
  - shows connection status, adapter ID, protocol and battery voltage
- **Fault Codes**: read stored, pending and permanent DTCs (modes 03 / 07 / 0A) with offline descriptions, and clear codes (mode 04) after a confirmation
- **Live Data**: engine RPM, vehicle speed, coolant temperature, engine load, throttle position, control module voltage, intake air temperature and adapter voltage
- **Terminal**: raw ELM327 AT / OBD command console
- **Profiles**: bundled community vehicle profiles (Mazda 3 BM 2015, Dacia Sandero Stepway Mk3 2021)
- VIN reading (mode 09 PID 02)

## Adapter support

| Adapter type | Status |
| --- | --- |
| Mock simulator | Works |
| Bluetooth Classic ELM327 (e.g. cheap "OBDII" adapters) | Implemented |
| BLE ELM327 (vLinker, OBDLink CX, Vgate iCar style) | Implemented |
| Wi-Fi ELM327 | Implemented |

Very cheap clone ELM327 adapters sometimes have firmware bugs; if something misbehaves, try the Terminal tab and share the raw responses in an issue.

## Car notes

### Mazda 3 (2015, 3rd gen BM)
- Uses two CAN buses: **HS-CAN (500 kbps, pins 6/14)** for engine, gearbox and ABS, and **MS-CAN (125 kbps, pins 3/11)** for body, instrument cluster and comfort modules.
- A basic ELM327 only reaches HS-CAN. Reading MS-CAN modules needs an adapter with HS/MS-CAN switching.

### Dacia Sandero Stepway (2021, Mk3)
- Built on the Renault CMF-B platform.
- **Security Gateway (SGW):** reading fault codes and live data works normally, but clearing codes, actuator tests or coding on some modules can be blocked at the OBD port. Open OBD2 does not bypass the gateway.

## Download and install the APK

1. Open the [Actions tab](https://github.com/xMajorSavage/open-obd2/actions) and click the latest **Android CI** run on `main`.
2. Under **Artifacts**, download **app-debug-apk** and unzip it.
3. On your Android phone (Android 10 or newer), open `app-debug.apk` and allow installing from that source when asked.

Tagged releases (`v*`) also attach the APK to a [GitHub Release,](https://github.com/xMajorSavage/open-obd2/releases).

## Build from source

Requirements: JDK 17 and the Android SDK (platform 35).

```bash
git clone https://github.com/xMajorSavage/open-obd2.git
cd open-obd2
./gradlew test               # unit tests (pure Kotlin modules run without a device)
./gradlew :app:assembleDebug # APK at app/build/outputs/apk/debug/app-debug.apk
```

## Project structure

```
app/                     Android app (Jetpack Compose, Material 3) + Bluetooth/BLE/Wi-Fi transports
core/transport/          ObdTransport interface + MockElm327Transport simulator (pure Kotlin)
core/obd-protocol/       ELM327 session, Mode 01 decoders, DTC parser + dictionary, VIN decoder, formula evaluator
core/vehicle-profiles/   Vehicle profile data classes, JSON loader and validator
profiles/                Community vehicle profiles (JSON), bundled into the app assets
```

## Contribute a car profile

Profiles live in [`profiles/`](profiles/) as JSON files named `<id>.json`. Copy an existing one, fill in your car's buses, modules and PIDs, run `./gradlew :core:vehicle-profiles:test` to validate it, and open a pull request. See [CONTRIBUTING.md](CONTRIBUTING.md).

## Roadmap

- Phase 1: transports, simulator, standard OBD-II (codes, live data, VIN), profiles, CI
- Next: use profile PIDs (Mode 21/22) on the Live Data screen, data logging and CSV export, freeze frame (mode 02), emissions readiness (mode 01 PID 01), more community profiles

## Safety

Only use diagnostic apps while the vehicle is safely parked. Clearing codes also resets readiness monitors, which can matter for an MOT / emissions test.

## License

[GPL-3.0](LICENSE). Anyone can use, study, modify and share this app, and any distributed modified version must stay open source under the same license.
