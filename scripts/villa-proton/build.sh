#!/bin/bash
# costruisci.sh: ntdll.so e wineserver della v9, prima identici poi con 65536 posti
export HOME=/root; . /root/.cargo/env; cd /root/wine; export NTSYNC_ANDROID_DIR=/root/ntsync-android
S=build-scripts/build-step-arm64ec.sh; T=$HOME/Android/Sdk/ndk/27.3.13750724/toolchains/llvm/prebuilt/linux-x86_64/bin
sed -i 's/--with-ffmpeg/--without-ffmpeg/' $S
p(){ echo "$(date +%T) $*"; }
if [ ! -f /root/.fatto_conf ]; then
 p autogen; bash autogen.sh >/wb/l_autogen.txt 2>&1 || { p KO autogen; tail -5 /wb/l_autogen.txt; exit 1; }
 p attrezzi; bash build-scripts/build-step0.sh >/wb/l_step0.txt 2>&1 || { p KO step0; tail -8 /wb/l_step0.txt; exit 1; }
 p sysvshm; bash $S --build-sysvshm >/wb/l_shm.txt 2>&1; tail -1 /wb/l_shm.txt
 p ntsync; bash $S --build-ntsync-android >/wb/l_nts0.txt 2>&1; tail -1 /wb/l_nts0.txt
 p configure; bash $S --configure >/wb/l_conf.txt 2>&1; tail -3 /wb/l_conf.txt; [ -f Makefile ] || exit 1
 touch /root/.fatto_conf
fi
eval "$(sed -n '/^export /p' $S)"
giro(){ make -j16 dlls/ntdll/ntdll.so server/wineserver >/wb/l_make_$1.txt 2>&1 || { p KO make; tail -15 /wb/l_make_$1.txt; exit 1; }
 mkdir -p /wb/$1; cp dlls/ntdll/ntdll.so server/wineserver /wb/$1/; $T/llvm-strip --strip-unneeded /wb/$1/ntdll.so; $T/llvm-strip /wb/$1/wineserver; ls -la /wb/$1; }
p "giro identico"; giro originale
cd /root/ntsync-android; git checkout -q . ; git apply --check /wb/ntsync-65536-slots.diff && git apply /wb/ntsync-65536-slots.diff || { p KO patch; exit 1; }
p prove; cargo test --release -q -- --test-threads=1 2>&1 | grep -E "test result|FAILED|panicked" | head
cd /root/wine; p "ntsync 65536"; bash $S --build-ntsync-android >/wb/l_nts1.txt 2>&1; tail -1 /wb/l_nts1.txt
p "giro corretto"; giro posti65536; p FINITO
