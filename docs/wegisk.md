# Wegisk • paired preview

Wegisk runs beside an existing Magisk installation. The two APKs use
`io.github.wohdek21.wegisk`, not the official manager ID. No phone root is
required. The `:wear` APK includes neither upstream manager UI nor boot tools.
`:mobile` is the controller and `:link` holds common UI, transfer and update checks.
The upstream `:apk`, `:core`, native tools and their build path remain available.

## Build

Use JDK 25, `ANDROID_HOME`, platform `android-37.1` and build tools `37.0.0`.
From the repository root (no Magisk NDK or native build needed):

```sh
./app/gradlew -p app -PpairedOnly -PwegiskCode=1 \
  :link:testDebugUnitTest :wear:assembleDebug :mobile:assembleDebug
```

Install `app/wear/build/outputs/apk/debug/wear-debug.apk` on the watch and
`app/mobile/build/outputs/apk/debug/mobile-debug.apk` on the phone. Use both
artifacts from the **same** Actions run. Debug keys differ across fresh runners;
for in-place upgrades, keep the same private signing key on a trusted builder and
increment `wegiskCode`. Debug artifacts are for testing, not production releases.

## Pair and review

1. Use a paired Android phone and Wear OS watch (both API 30+, Google Play
   services). Set a watch PIN. On the owner profile grant Wegisk root from the
   existing manager. Target: Magisk 31.1+, database schema v13 as in this fork.
2. On the watch check status and tap **Link phone** with one nearby phone.
   On the phone choose **Refresh watch**. A session runs for at most ten minutes
   in the foreground. Exit the watch screen or disconnect to stop serving.
3. Review ZIPs on the phone and compare the digest on the watch. A module can
   run arbitrary code as root; the digest checks transit, not trust. Reject files
   you do not recognize. Reboot manually after installs or settings changes.
4. Superuser shows durable policies for eligible owner apps (up to 300, existing
   policies first; no shared UIDs). Grants are permanent, revoke removes the rule.
   Live SU prompts stay in the original manager. Changes require a watch credential
   and expire after two minutes. System settings cover Zygisk and mount namespace.
5. Updates checks GitHub releases and accepts user-selected Wegisk APKs. The
   destination verifies the target, package, signing key and version before handing
   off to Android. Some Wear OS builds lack an interactive package installer;
   use ADB on those devices. No automatic Magisk core flashing or boot patching.

## Review before deployment

The bridge uses Play Services Data Layer RPC (same application ID and signing
certificate), a nearby node, per-session token and a fixed action list. There is
no network port or generic shell endpoint. Transfers are sequential, capped at
32 MiB and staged privately. SU administration needs installed package visibility
on the watch. The app uses Magisk's CLI and internal tables; validate on the
specific firmware and database revision before relying on them. Back up first.

Device smoke test: verify offline and denied-root states, round-screen scrolling,
PIN rejection, timeout, disconnect, mismatched APK and ZIP rejection, policy
read-back after granting/revoking a test app, and module state after reboot.
