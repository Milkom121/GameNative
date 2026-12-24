#!/bin/bash
# dentro il contenitore: scarica tutto in parallelo
set -u; export HOME=/root; C=$(cat /wb/commit); cd /root
dpkg --add-architecture i386
apt-get update -qq >/dev/null && DEBIAN_FRONTEND=noninteractive apt-get install -y -qq build-essential gcc-multilib g++-multilib mingw-w64 git wget curl unzip flex bison gettext autoconf automake libtool pkg-config zstd xz-utils python3 perl libfreetype6-dev libpng-dev zlib1g-dev libfreetype6-dev:i386 libpng-dev:i386 zlib1g-dev:i386 ca-certificates >/dev/null 2>&1; echo "apt $?"
( mkdir -p termuxfs/aarch64 && cd termuxfs/aarch64 && wget -q https://github.com/GameNative/termux-on-gha/releases/download/build-20260218/termuxfs-aarch64.tar && tar -xf termuxfs-aarch64.tar && rm termuxfs-aarch64.tar; echo "termuxfs $?" ) &
( mkdir -p Android/Sdk/ndk && cd Android/Sdk/ndk && wget -q https://dl.google.com/android/repository/android-ndk-r27d-linux.zip && unzip -q android-ndk-r27d-linux.zip && mv android-ndk-r27d 27.3.13750724 && rm *.zip; echo "ndk $?" ) &
( mkdir -p toolchains && cd toolchains && wget -q https://github.com/bylaws/llvm-mingw/releases/download/20250920/llvm-mingw-20250920-ucrt-ubuntu-22.04-x86_64.tar.xz && tar -xf *.tar.xz && rm *.tar.xz; echo "mingw $?" ) &
( curl -sSf https://sh.rustup.rs | sh -s -- -y -q --profile minimal --default-toolchain 1.100.1 -t aarch64-linux-android >/dev/null 2>&1; echo "rust $?" ) &
( git clone -q --depth 1 -b v0.2.0 https://github.com/GameNative/ntsync-android ntsync-android; echo "ntsync $? $(git -C ntsync-android rev-parse --short HEAD)" ) &
( mkdir wine && cd wine && git init -q && git remote add origin https://github.com/GameNative/proton-wine && git fetch -q --depth 1 origin $C && git checkout -q FETCH_HEAD; echo "wine $? $(git rev-parse HEAD)" ) &
wait; echo PRONTO; du -sh /root/* 2>/dev/null
