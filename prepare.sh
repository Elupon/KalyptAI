#!/usr/bin/env bash
set -euo pipefail
T=$(mktemp -d)
A=app/src/main/assets
J=app/src/main/jniLibs/arm64-v8a
mkdir -p $A/tessdata $J
get() { curl -fsSL --retry 5 -o "$2" "$1"; }
get https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip $A/vosk.zip
for l in rus eng; do get https://github.com/tesseract-ocr/tessdata_fast/raw/4.1.0/$l.traineddata $A/tessdata/$l.traineddata; done
B=https://packages.termux.dev/apt/termux-main
get $B/dists/stable/main/binary-aarch64/Packages $T/Packages
for p in proot libtalloc libandroid-shmem; do
  f=$(awk -v p="$p" '$1=="Package:"{n=$2} $1=="Filename:"&&n==p{print $2}' $T/Packages)
  get $B/$f $T/$p.deb
  dpkg-deb -x $T/$p.deb $T/root
done
U=$T/root/data/data/com.termux/files/usr
cp $U/bin/proot $J/libproot.so
cp $U/libexec/proot/loader $J/libproot-loader.so
cp -L $U/lib/libtalloc.so.2 $J/libtalloc.so
cp $U/lib/libandroid-shmem.so $J/
