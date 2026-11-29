# Original synthetic pattern viewer

`tr.curu.peaqpattern` is an independent test helper. It draws only original pixels on a 1920×1080 logical canvas scaled to its window, with landscape orientation and hidden system bars. It requests no permissions and performs no USB, network, file, or clipboard operations. It is not a display driver and does not modify the vendor application.

The `pattern` activity string extra accepts `solid` (black, default), `checker` (64×64 logical black/white tiles), `region` (black plus a 256×256 logical white square at the top left), and `colors` (left-to-right pure red, green, blue thirds, added in v1.1). The activity is singleTask; another explicit activity intent updates the existing surface without opening another UI.

Build requires Android SDK platform/build tools and a JDK. Compile the Java source against android.jar; dex with D8; package the manifest with aapt2; add classes.dex, align, and sign with a private development key outside the repository. The prepared version was built with SDK platform37, build-tools36.0.0, minSDK30 and targetSDK36, then installed and visually checked on SM-S926B. APKs and signing files stay outside Git.

Example, with the selected wireless ADB endpoint in `TARGET`:

```sh
adb -s "$TARGET" shell am start -n tr.curu.peaqpattern/.PatternActivity --es pattern checker
adb -s "$TARGET" shell am start -n tr.curu.peaqpattern/.PatternActivity --es pattern solid
adb -s "$TARGET" shell am start -n tr.curu.peaqpattern/.PatternActivity --es pattern region
```

For payload recording, prefer single-app sharing and verify the actual projection. On the tested vendor consent screen, single-app sharing was explicitly disabled as unsupported by the application. Whole-screen recording requires the helper to remain the only visible surface, with notifications and floating windows suppressed, and an operator-confirmed baseline. Never arm bulk capture at the consent screen, launcher, app chooser, terminal, or ordinary content. Use a fresh explicit START and a bounded capture; discard on any unexpected surface. Rendering alone is not evidence of correct frame encoding or physical panel acceptance.
