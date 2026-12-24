`gameinput.dll` is built from https://github.com/andrew-ld/gameinput2xinput
(commit d8df280145526a64eb6f3b5e0c01dd64a2f16e38, GPL-3.0), unmodified, Release x64.
It forwards the GameInput API, which Wine lacks, to XInput. Used by STEAM_1771300.kt.

`proton-11.0-3-arm64ec-9/` holds ntdll.so and wineserver of GameNative's Proton 11.0-3 (LGPL-2.1), rebuilt with
a larger ntsync object table (ntsync-android, LGPL-3.0). Used by ProtonSlotsPatch.kt for Sekiro.
Sources, patch and build steps: `scripts/villa-proton`.
