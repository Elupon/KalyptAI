#!/usr/bin/env bash
set -euo pipefail
rm -f app/src/main/res/drawable/icon.xml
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

# Движок генерации картинок: отдельная программа внутри APK
git clone --depth 1 --recursive --shallow-submodules https://github.com/leejet/stable-diffusion.cpp $T/sd
cmake -S $T/sd -B $T/sdb -DCMAKE_TOOLCHAIN_FILE=$ANDROID_HOME/ndk/27.2.12479018/build/cmake/android.toolchain.cmake \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release \
  -DBUILD_SHARED_LIBS=OFF -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DSD_WEBP=OFF -DSD_WEBM=OFF \
  -DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16
cmake --build $T/sdb --target sd-cli -j "$(nproc)"
cp "$(find $T/sdb -type f -name sd-cli | head -n 1)" $J/libsd.so

# Зрение: программа llama-mtmd-cli внутри APK
git clone --depth 1 --branch b12445 https://github.com/ggml-org/llama.cpp $T/llama
cmake -S $T/llama -B $T/llb -DCMAKE_TOOLCHAIN_FILE=$ANDROID_HOME/ndk/27.2.12479018/build/cmake/android.toolchain.cmake \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release \
  -DBUILD_SHARED_LIBS=OFF -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DLLAMA_CURL=OFF -DLLAMA_OPENSSL=OFF \
  -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_SERVER=OFF -DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16
cmake --build $T/llb --target llama-mtmd-cli -j "$(nproc)"
cp "$(find $T/llb -type f -name llama-mtmd-cli | head -n 1)" $J/libmtmdcli.so

# Музыка: ace-lm и ace-synth внутри APK
git clone --depth 1 --recurse-submodules --shallow-submodules https://github.com/ServeurpersoCom/acestep.cpp $T/ace
cmake -S $T/ace -B $T/aceb -DCMAKE_TOOLCHAIN_FILE=$ANDROID_HOME/ndk/27.2.12479018/build/cmake/android.toolchain.cmake \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release \
  -DBUILD_SHARED_LIBS=OFF -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16
cmake --build $T/aceb --target ace-lm ace-synth -j "$(nproc)"
cp "$(find $T/aceb -type f -name ace-lm | head -n 1)" $J/libacelm.so
cp "$(find $T/aceb -type f -name ace-synth | head -n 1)" $J/libacesynth.so
