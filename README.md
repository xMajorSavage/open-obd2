# Open OBD2

**Free, open-source, offline-first Android OBD2 scanner.** No ads, no paywall, no account, no cloud.

Most free OBD2 apps lock useful features behind subscriptions. Open OBD2 aims to give every feature away for free, keep everything on your phone, and let the community add support for specific cars through simple JSON **vehicle profiles**.

> Status: **v0.2.0 (Phase 2).** Verified on a real 2015 Mazda 3 over Bluetooth Classic (ELM327 v1.5, ISO 15765-4 CAN 11/500).

## Download and install the APK (no unzipping needed)

1. Open [GitHub Releases](https://github.com/xMajorSavage/open-obd2/releases) and tap the latest release (e.g. **Open OBD2 v0.2.0**).
2. Download `open-obd2-v0.2.0-debug.apk` directly on your Android phone (Android 10 or newer).
3. Open the APK and allow installing from that source when asked.

Every push to `main` also uploads a build artifact on the [Actions tab](https://github.com/xMajorSavage/open-obd2/actions).

## Features (v0.2.0)

- **Connect**:
  - One-tap **Reconnect** to your last-used adapter
  - **Bluetooth Classic** (paired ELM327 adapters sorted to the top with an `OBD2` badge)
  - **Bluetooth Low Energy (BLE)** (FFF0 / FFE0 / Nordic UART serial services)
  - **Wi-Fi** ELM327 adapters (TCP, default `192.168.0.10:35000`)
  - Built-in **Mock Simulator** to test every feature without a car
  - Shows full detected protocol (`ISO 15765-4 (CAN 11/500)`), adapter ID, battery voltage, VIN and discovered sensor count
- **Faults & Diagnostics**:
  - **OBD-II**: Stored (Mode 03), Pending (Mode 07) and Permanent (Mode 0A) fault codes with **420+ offline DTC descriptions** (generic SAE J2012 + Mazda & Renault/Dacia manufacturer codes) and severity/system tags
  - **Full Car Scan (UDS)**: multi-module UDS `19 02 FF` scanner for every ECU in the selected vehicle profile (ECM/PCM, ABS/ESC, UCH/BCM, Airbag/SRS, Cluster, EPS, HVAC), per-module UDS `14 FF FF FF` clearing, and clear **NRC 0x33 Renault/Dacia Security Gateway (SGW)** detection
  - **Freeze Frame & MOT Readiness**: Mode 02 Freeze Frame snapshot + Mode 01 PID 01 Emissions / MOT readiness monitors (petrol & diesel)
- **Live Data**:
  - Auto-discovers supported Mode 01 PIDs (`0100`..`0180`) across a **65-sensor SAE J1979 catalog**
  - Search bar, Starred favourites and category filters
  - Inline real-time **sparkline graphs** on every card + tap to expand a live chart with Min / Avg / Max
  - **CSV Trip Logging**: record timestamped live sensor runs, save straight to `Downloads/OpenOBD2/` or share via Android ShareSheet
- **Terminal**: raw ELM327 AT / OBD command console with quick-command chips
- **Profiles**: bundled community JSON profiles (2015 Mazda 3 BM, 2021 Dacia Sandero Stepway Mk3) with live Mode 22 custom PID reads

## Car notes

### Mazda 3 (2015, 3rd gen BM)
- Uses two CAN buses: **HS-CAN (500 kbps, pins 6/14)** for engine, gearbox, ABS, EPS and airbags, and **MS-CAN (125 kbps, pins 3/11)** for body and instrument cluster.
- A basic ELM327 only reaches HS-CAN. Reading MS-CAN modules needs an adapter with HS/MS-CAN switching (such as vLinker or OBDLink MX+).

### Dacia Sandero Stepway (2021, Mk3)
- Built on the Renault CMF-B platform.
- **Security Gateway (SGW):** reading fault codes (OBD-II and UDS `19 02 FF`) and live data works normally, while clearing codes (`14 FF FF FF`), actuator tests or coding on protected modules can return **NRC 0x33 (Security Access Denied)** at the OBD port. Open OBD2 detects and explains this clearly and does not bypass the gateway.

## Build from source

Requirements: JDK 17 and the Android SDK (platform 35).

```bash
git clone https://github.com/xMajorSavage/open-obd2.git
cd open-obd2
./gradlew test               # unit tests
./gradlew :app:assembleDebug # APK at app/build/outputs/apk/debug/app-debug.apk
```

## License

[GPL-3.0](LICENSE).
