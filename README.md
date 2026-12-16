# MetroFuse

<img src="assets/app-icons/metrofuse/original.svg" alt="MetroFuse logo" width="96" />

MetroFuse is an offline-first music player for iPhone and iPad (iOS and iPadOS 17 or later). This repository contains only the iOS app: the Xcode project in `iosApp/` and the Kotlin Multiplatform code in `shared/` that it builds into the `Shared` framework.

## PSA

This build is fully vibe-coded, unless supervised by a known iOS developer.


## Build

Building needs a Mac with Xcode and JDK 25.

- Only real devices are supported (no iOS Simulator target). `make ios-build` checks that the app builds for a device.
- `make ipa-debug` builds an unsigned `dist/MetroFuse.ipa` quickly (unoptimized); `make ipa-release` builds the optimized version, which is slow and needs more memory. Both save a log in `logs/`. Sign the IPA before sideloading with AltStore, SideStore or Sideloadly.
- Or open `iosApp/iosApp.xcodeproj` in Xcode, pick your team under **Signing & Capabilities**, and run.

See [installation](docs/install/README.md) for installing a built IPA.

Based on [MetroFuse](https://github.com/956tris/MetroFuse), whom itself is a fork of [Metrolist KMP](https://github.com/MetrolistGroup/Metrolist). Licensed under the [GNU GPL v3](LICENSE). All credits lead to the original owners.
