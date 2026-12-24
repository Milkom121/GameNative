# Proton 11.0-3-arm64ec-9 with 65,536 ntsync slots

`assets/villa/proton-11.0-3-arm64ec-9/{ntdll.so,wineserver}` replace the same two files of the stock
package (see `ProtonSlotsPatch.kt`). Without them Sekiro crashes shortly after loading a save.

- Wine source: https://github.com/GameNative/proton-wine at the commit in `commit` (LGPL-2.1).
- ntsync source: https://github.com/GameNative/ntsync-android v0.2.0 (LGPL-3.0) plus `ntsync-65536-slots.diff`,
  which is https://github.com/joshuatam/ntsync-android/pull/2.

To rebuild, mount this folder as `/wb` in an `ubuntu:24.04` container, then run `prepare.sh` and `build.sh`.
The build first makes the unmodified pair (`originale/`) to compare with the stock files, then the patched one.
Drop all this once a stock Proton build ships the larger table.
