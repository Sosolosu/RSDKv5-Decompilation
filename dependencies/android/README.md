# Android

## Install dependencies

* libogg: [Download](https://xiph.org/downloads/) and unzip it in `dependencies/android/libogg`.

* libtheora: [Download](https://xiph.org/downloads/) and unzip it in `dependencies/android/libtheora`.

## Set up symlinks

* Ensure the symbolic links in `[root]/android/app/jni` are correct:
  * `Game` -> root of the Mania repository (or any other game that you may be compiling)
  * Extra symbolic links can be added for things like mods, **as mods do not use the local files for logic.** Just ensure that there are `CMakeLists.txt` files at the root of them. 
  
    To add symbolic links, do the following:
      * Windows: `mklink /d "[name-of-symlink]" "[path]"`
      * Linux: `ln -s "[path]" "[name-of-symlink]"`
* Open `[root]/android/` in Android Studio, install the NDK and everything else that it asks for, and build.

**Please note that GL shaders are required, or you may get a black screen or crash.** Read [the Shaders question in the FAQ](../../FAQ.md#q-why-arent-videosfilters-working-while-using-gl) for a guide on how to install them.


## Common build issues (Windows)
### `make: *** INTERNAL: readdir: No such file or directory`
Delete `android/app/build` and try again. This occurs when the path is short enough to build, but too long for a rebuild. 
### `make: Interrupt/exception caught (code = 0xc0000005)`
Your paths are too long. Try renaming the symbolic links to something shorter, or make a symbolic link to RSDKv5 closer to the root of the drive and open the project through there (e.x. C:/RSDKv5/android). *I haven't had either issue since I did this.*


## On-screen controls
While no physical gamepad is connected, a touch gamepad is drawn over the game: a D-pad on the left, four face buttons (A, B, X, Y) on the right and a START button at the top. As soon as a Bluetooth/USB controller connects the on-screen controls disappear and the controller takes over player 1; they come back when it disconnects.

* Mania treats A, B and X as jump, Y swaps characters in Encore and START pauses.
* Taps that don't start on a control are still sent to the game as touches, so menus keep working.
* The layout lives in `android/app/src/main/java/org/rems/rsdkv5/TouchControlsView.java` (sizes scale with the screen). The bit layout it sends to the engine is `VirtualInputMasks` in `RSDKv5/RSDK/Input/Paddleboat/PDBInputDevice.hpp`.

## Mods
* **Data mods** (sprites, music, scenes, `mod.ini` + files, XML/script replacements) work as-is: put them in `mods/` inside the data folder you picked in the launcher.
* **Mods with native logic** can't use the Windows `.dll`. They must be compiled for Android (same ABI as the engine, `LinkModLogic`/`modInfo` exported, same `engineVer`/`modLoaderVer`) and either:
  1. compiled into the APK by adding the mod's folder (with a `CMakeLists.txt`) as a symlink in `android/app/jni`, as described above (this is the reliable way), or
  2. dropped in the mod's folder as `lib<Name>.so` next to `mod.ini` (set `LogicFile=<Name>.so`). The engine copies it into app-private storage and loads it from there. This path is best-effort: it only works if the library was built for the device ABI, and Android versions/vendors may refuse it.

## Performance
* Build the **release** variant for normal play. Debug builds are also compiled with `-O2` now, but release is still faster and smaller.
* `android/gradle.properties` builds `arm64-v8a;armeabi-v7a` only. Use `ABIFILTERS=arm64-v8a` for the fastest build/smallest APK; add `x86_64` only for emulators.
