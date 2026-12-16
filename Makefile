.DEFAULT_GOAL := help

.PHONY: help
help:
	@echo "Available targets:"
	@echo "  ios-project   Check that the Xcode project exists"
	@echo "  ios-build     Build the iOS app for a device (unsigned, no IPA)"
	@echo "  ipa-debug     Debug unsigned IPA: unoptimized, fast to build (log in logs/)"
	@echo "  ipa-release   Release unsigned IPA: optimized, slow to build (log in logs/)"
	@echo "  ipa           Same as ipa-debug"
	@echo "  ios-ipa       Build an unsigned IPA in dist/"
	@echo "  ios-test      Run Swift syntax checks on iosApp"
	@echo "  ios-clean     Clean iOS build artifacts"
	@echo "  test          Compile the shared tests for iOS devices (they cannot run without a simulator)"
	@echo "  lint          Run ktlint checks"
	@echo "  format        Format Kotlin files with ktlint"
	@echo "  clean         Clean Gradle build artifacts"
	@echo "  clean-all     Clean Gradle and iOS build artifacts"

.PHONY: ipa ipa-debug ipa-release ios-project ios-build ios-ipa ios-test ios-clean
ipa: ipa-debug

ipa-debug:
	HEAP=$(HEAP) ./scripts/ipa.sh

ipa-release:
	RELEASE=1 HEAP=$(HEAP) ./scripts/ipa.sh

ios-project:
	@echo "Checking Xcode project structure..."
	test -f iosApp/iosApp.xcodeproj/project.pbxproj && echo "✅ iosApp.xcodeproj is ready."

ios-build:
	./scripts/build_ios.sh --device

ios-ipa:
	./scripts/build_ios.sh --ipa

ios-test:
	@echo "Testing iOS App Swift syntax integrity..."
	find iosApp -name "*.swift" -print0 | xargs -0 xcrun --sdk iphoneos swiftc -target arm64-apple-ios17.0 -parse
	@echo "All iOS Swift files verified successfully."

ios-clean:
	./scripts/build_ios.sh --clean

.PHONY: test lint format
test:
	./gradlew :shared:linkDebugTestIosArm64

lint:
	./gradlew ktlintCheck

format:
	./gradlew ktlintFormat

.PHONY: clean clean-all
clean:
	./gradlew clean

clean-all:
	./gradlew clean
	rm -rf build/ dist/ logs/ iosApp/build iosApp/DerivedData
