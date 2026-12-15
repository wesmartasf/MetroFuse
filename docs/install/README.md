# Install MetroFuse

MetroFuse for iPhone and iPad needs iOS or iPadOS 17 or later.

## Get the package

Two manual workflows on the Actions tab build an unsigned `MetroFuse.ipa`: **Build iOS (Debug)** is unoptimized and quick to build, and **Build iOS (Release)** is optimized and slow. Download the IPA from the run's artifacts. On a Mac, `make ipa-debug` or `make ipa-release` writes `dist/MetroFuse.ipa`.

## Install

The IPA is unsigned. Sign and install it with AltStore, SideStore, Sideloadly or TrollStore, or build and run the app from Xcode with your own Apple ID selected under **Signing & Capabilities**.

Apps signed with a free Apple ID expire after seven days and must be refreshed or reinstalled.
