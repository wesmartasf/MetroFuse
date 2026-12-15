# Install MetroFuse

MetroFuse for iPhone and iPad needs iOS or iPadOS 17 or later.

## Get the package

The **Verify iOS** workflow builds an unsigned `MetroFuse.ipa` when it is run manually from the Actions tab; download it from the run's artifacts. You can also build it on a Mac with `make ios-ipa`, which writes `dist/MetroFuse.ipa`.

## Install

The IPA is unsigned. Sign and install it with AltStore, SideStore, Sideloadly or TrollStore, or build and run the app from Xcode with your own Apple ID selected under **Signing & Capabilities**.

Apps signed with a free Apple ID expire after seven days and must be refreshed or reinstalled.
