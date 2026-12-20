#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/.."
kit=third_party/translate-kit
rev=2dcdcb1559ed405d65ae1ff1e786d3a5ebb933c4
if [ ! -d "$kit/.git" ]; then
    git clone --depth 1 --branch v0.1.0 https://github.com/marcosholgado/translate-kit.git "$kit"
fi
cd "$kit"
test "$(git rev-parse HEAD)" = "$rev"
git submodule update --init --depth 1 third_party/cld2 third_party/translations
git -C third_party/translations submodule update --init --recursive --depth 1 \
    inference/3rd_party/ssplit-cpp \
    inference/marian-fork/src/3rd_party/sentencepiece \
    inference/marian-fork/src/3rd_party/intgemm \
    inference/marian-fork/src/3rd_party/ruy \
    inference/marian-fork/src/3rd_party/simd_utils
bash scripts/apply-engine-patches.sh

# The pinned engine contains nested git submodules. Apply each change in its
# owning repository and verify already-patched checkouts on subsequent builds.
patch_dir="$PWD/../../tools"
apply_android_patch() {
    if ! git -C "$1" apply --reverse --check "$patch_dir/$2.patch" 2>/dev/null; then
        git -C "$1" apply "$patch_dir/$2.patch"
    fi
}
apply_android_patch . android-bergamot
apply_android_patch third_party/translations android-marian
apply_android_patch third_party/translations/inference/marian-fork/src/3rd_party/ruy android-ruy

# Stage the pinned JNI bindings in the library's standard Kotlin source set.
bindings=../../bergamot/src/main/kotlin
mkdir -p "$bindings"
cp -R android/translate-kit/src/main/java/io "$bindings/"
