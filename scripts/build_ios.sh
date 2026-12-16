#!/usr/bin/env bash
set -euo pipefail

root_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root_dir"

dist_dir="$root_dir/dist"
build_dir="$root_dir/iosApp/build"
derived_data_dir="$root_dir/iosApp/DerivedData"
scheme="iosApp"
project_path="$root_dir/iosApp/iosApp.xcodeproj"
bundle_id="com.metrofuse.MetroFuseApp"

mode="device"
configuration="Debug"
fast=false

while [[ $# -gt 0 ]]; do
  case "$1" in
    --ipa|--release)
      mode="ipa"
      configuration="Release"
      shift
      ;;
    --device)
      mode="device"
      configuration="Debug"
      shift
      ;;
    --fast)
      # Unoptimized Kotlin framework and Swift: much faster, less memory, slower app.
      fast=true
      shift
      ;;
    --clean)
      echo "Cleaning iOS build artifacts..."
      rm -rf "$build_dir" "$derived_data_dir" "$dist_dir/MetroFuse.ipa" "$dist_dir/MetroFuse.app"
      echo "Clean finished."
      exit 0
      ;;
    *)
      echo "Unknown option: $1"
      echo "Usage: $0 [--device|--ipa] [--fast] [--clean]"
      exit 1
      ;;
  esac
done

mkdir -p "$dist_dir"

if [[ "$fast" == true ]]; then
  configuration="Debug"
  # Keep release behaviour (no verbose logging, no plain HTTP) in the unoptimized build.
  export METROFUSE_DEBUG=false
fi

if ! command -v xcodebuild &>/dev/null; then
  echo "Error: xcodebuild is not available on this environment (requires macOS)." >&2
  exit 1
fi

# IOS_SPM_DIR keeps Swift package checkouts (Sentry) in a fixed folder that CI can cache.
spm_args=()
if [[ -n "${IOS_SPM_DIR:-}" ]]; then
  spm_args=(-clonedSourcePackagesDirPath "$IOS_SPM_DIR")
fi

marketing_version="$(bash "$root_dir/scripts/ios_version.sh")"
build_version="$marketing_version"

echo "=================================================="
echo " Building MetroFuse iOS ($configuration - Mode: $mode)"
echo "=================================================="

if [[ "$mode" == "ipa" ]]; then
  echo "Step 1: Preparing app bundle for IPA packaging..."
  archive_path="$build_dir/MetroFuse.xcarchive"
  rm -rf "$archive_path"
  
  xcodebuild archive \
    -project "$project_path" \
    -scheme "$scheme" \
    -configuration "$configuration" \
    -destination 'generic/platform=iOS' \
    -archivePath "$archive_path" \
    ${spm_args[@]+"${spm_args[@]}"} \
    CODE_SIGNING_ALLOWED=NO \
    CODE_SIGNING_REQUIRED=NO \
    CODE_SIGN_IDENTITY="" \
    AD_HOC_CODE_SIGNING_ALLOWED=YES \
    ENABLE_DEBUG_DYLIB=NO \
    ARCHS=arm64 \
    COMPILER_INDEX_STORE_ENABLE=NO \
    MARKETING_VERSION="$marketing_version" \
    CURRENT_PROJECT_VERSION="$build_version"
  app_bundle=$(find "$archive_path/Products/Applications" -name "*.app" -type d | head -n 1)

  if [[ -z "$app_bundle" || ! -d "$app_bundle" ]]; then
    echo "Error: Could not find built .app bundle to package IPA."
    exit 1
  fi

  app_info="$app_bundle/Info.plist"
  executable_name="$(/usr/libexec/PlistBuddy -c 'Print :CFBundleExecutable' "$app_info")"
  executable="$app_bundle/$executable_name"
  [[ "$(/usr/libexec/PlistBuddy -c 'Print :DTPlatformName' "$app_info")" == "iphoneos" ]]
  [[ "$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$app_info")" == "$bundle_id" ]]
  [[ "$(/usr/libexec/PlistBuddy -c 'Print :CFBundleShortVersionString' "$app_info")" == "$marketing_version" ]]
  [[ "$(/usr/libexec/PlistBuddy -c 'Print :CFBundleVersion' "$app_info")" == "$build_version" ]]
  [[ "$(/usr/libexec/PlistBuddy -c 'Print :CADisableMinimumFrameDurationOnPhone' "$app_info")" == "true" ]]
  lipo "$executable" -verify_arch arm64
  xcrun vtool -show-build "$executable" | grep -Eq 'platform[[:space:]]+IOS$'

  echo "Step 2: Creating unsigned IPA package in dist/..."
  payload_dir="$build_dir/Payload"
  rm -rf "$payload_dir" "$dist_dir/MetroFuse.ipa"
  mkdir -p "$payload_dir"
  cp -R "$app_bundle" "$payload_dir/"
  
  (cd "$build_dir" && zip -qr "$dist_dir/MetroFuse.ipa" Payload)
  unzip -tq "$dist_dir/MetroFuse.ipa"
  echo "IPA package created: $dist_dir/MetroFuse.ipa"
  echo "You can install this IPA using AltStore, SideStore, TrollStore, or Sideloadly."

elif [[ "$mode" == "device" ]]; then
  echo "Step 1: Building for physical device..."
  xcodebuild build \
    -project "$project_path" \
    -scheme "$scheme" \
    -configuration "$configuration" \
    -destination 'generic/platform=iOS' \
    -derivedDataPath "$derived_data_dir" \
    ${spm_args[@]+"${spm_args[@]}"} \
    CODE_SIGNING_ALLOWED=NO \
    CODE_SIGN_IDENTITY="" \
    MARKETING_VERSION="$marketing_version" \
    CURRENT_PROJECT_VERSION="$build_version"

  echo "Device build complete. Use --ipa for an installable package."
fi
