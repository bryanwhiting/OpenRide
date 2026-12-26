# OpenRide agent notes

## GodotPrompter

The mini-games in `games/` are a Godot 4.7 project (GL Compatibility renderer).

- Before you implement or change any Godot system (scenes, input, UI, audio, shaders, 3D, tests), invoke the matching `godot-prompter:*` skill. The skill index is `godot-prompter:using-godot-prompter`.
- Before you build, report the pattern you picked, the alternative you rejected, and why.
- `docs/GAMES.md` is the source of truth for the Kotlin–Godot bridge contract and the shared framework.

## Bryan's fork (branch `bryan`)

This is Bryan's personal fork (`origin` = `bryanwhiting/OpenRide`). His mods live in the `bryan/` package and under the "Bryan" tab; keep them separate from upstream code.

**Every change ends with commit, push and deploy. Don't ask first, and don't leave work uncommitted.**

1. Test and build: `./gradlew --no-daemon -q :app:testDebugUnitTest :app:assembleDebugReal` (the snapshot tests sometimes fail with a Robolectric `UnsatisfiedLinkError`; rerun once before treating it as real).
2. Commit on `bryan` and `git push origin bryan`. Never push to upstream or to a Silvermine remote.
3. Deploy to the bike: `adb install -r app/build/outputs/apk/debugReal/app-debugReal.apk`, then open the app and check the change on screen.
4. If the bike can't be reached (Wireless debugging switches itself off and its port changes each time), still commit and push, then say plainly that the install is pending and what Bryan needs to turn on.

The one exception: if Bryan says he is mid-ride, hold the install until he says he's done.

Never commit `app/src/main/assets/bryan_sync.json`; it holds the Life sync token.
