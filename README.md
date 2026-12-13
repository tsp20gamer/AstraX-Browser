<div align="center">
<img src="assets/banner.png" alt="AstraX Browser" width="420">

# AstraX Browser

**Browse beyond the stars.** Fast. Private. Stellar.

A privacy-focused Android browser with a built-in ad blocker, media player,
download manager, reader mode, and private tabs.

</div>

## Build

Requirements: JDK 17, Android SDK 35.

```bash
./gradlew assembleDebug
```

The APK will be at `app/build/outputs/apk/debug/`.

A GitHub Actions workflow (`.github/workflows/build.yml`) also builds a debug
APK on every push to `main` — download it from the Actions tab artifacts.

## Identity

- Package: `com.shivateja.astrax`
- Developer: Shiva Teja — https://shivateja.cv

## Credits & License

AstraX is a fork of [Aurex Browser](https://github.com/aman-nitb-cse/Aurex-Browser)
by AMAN, rebranded with a new name, icon, and identity. Original project
documentation is preserved in `README-AUREX.md`.

Licensed under GPL-3.0, same as the original. See `LICENSE`.
