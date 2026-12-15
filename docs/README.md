# MetroFuse documentation

MetroFuse is built for iPhone and iPad only. The [README](../README.md) covers building, and the [installation guide](install/README.md) covers installing a built IPA.

Required legal and build inputs remain available as [translation attribution](translation-attribution), [fixture provenance](test-fixtures), [release history](changelog) and [security policy](../SECURITY).

## Crash reporting configuration

Crash reporting is disabled unless `SENTRY_DSN` is set in the build environment. The iOS app embeds this DSN from the shared build configuration and still requires the user's reporting consent. MetroFuse has no default Sentry project.

For GitHub Actions, configure the repository variables `SENTRY_DSN`, `SENTRY_ORG` and `SENTRY_PROJECT` for MetroFuse's own project, and the `SENTRY_AUTH_TOKEN` secret for iOS debug-symbol uploads. Uploads are skipped when those variables are absent. Leave them unset to build without remote crash reporting.

Reports include exception types and stack frames, but exclude request and credential payloads. Normal coroutine cancellation is not reported.

## Spicy Lyrics

Set `SPICY_LYRICS_CLIENT_KEY` in the build environment, Gradle properties or `local.properties` to the application's publishable key. Enable **Allow requests with no Origin header** for that key in the Spicy Lyrics dashboard for native calls.

Without a configured publishable key, lookup skips Spicy Lyrics and continues to the next provider.

## Rejected features

The following list preserves the upstream issue-triage policy. Do not apply it to bugs in existing functionality. MetroFuse's existing plugin architecture remains part of this fork.

- Liquid Glass UI.
- Other streaming services as music-playback backends.
- Google Play Store publication or distribution support.
- Comment sections.
- YouTube Shorts.
- Music alarms.
- New-music notifications.
- Multiple queues.
- Listen Together profile pictures taken directly from local storage without uploading them.
- Tizen TV support.
- A web/browser client.
- Audio visualizers.
- Custom app icons.

Playlist imports, artwork and scrobbling are separate from streaming backends.

## Writing to maintainers

Search open and closed issues and pull requests before filing a duplicate. Keep reports factual and include the app version, OS, reproduction steps and relevant diagnostics. Remove credentials and private account data. Ask a maintainer before proposing a listed rejected feature; playlist imports, artwork and scrobbling are separate from streaming backends.
