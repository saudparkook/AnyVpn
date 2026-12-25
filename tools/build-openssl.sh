#!/usr/bin/env bash
# Builds static OpenSSL for one Android ABI and installs it in the project.
#
#   tools/build-openssl.sh <openssl-source-dir> <ndk-dir> <abi> [jobs]
#
# Works from Git Bash on Windows as well as on Linux/macOS.
set -euo pipefail

SRC=$(cd "$1" && pwd)
export ANDROID_NDK_ROOT=$(cd "$2" && pwd)
ABI=$3
JOBS=${4:-2}
API=24

ROOT=$(cd "$(dirname "$0")/.." && pwd)
OUT=$ROOT/app/src/main/cpp/third_party/openssl/$ABI
BUILD=$(dirname "$SRC")/build-openssl-$ABI

case $ABI in
    arm64-v8a)   TARGET=android-arm64 ;;
    armeabi-v7a) TARGET=android-arm ;;
    x86_64)      TARGET=android-x86_64 ;;
    *) echo "unsupported ABI: $ABI" >&2; exit 1 ;;
esac

HOST=$(basename "$(ls -d "$ANDROID_NDK_ROOT"/toolchains/llvm/prebuilt/*)")
export PATH="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/$HOST/bin:$ANDROID_NDK_ROOT/prebuilt/$HOST/bin:$PATH"

# Git for Windows ships Perl without modules that IPC::Cmd depends on.
# OpenSSL only uses its can_run(), so stand in for that where it is broken.
SHIM=$(dirname "$SRC")/perl-shim
if ! perl -MIPC::Cmd=can_run -e 'can_run("sh") or exit 1' 2>/dev/null; then
    mkdir -p "$SHIM/IPC"
    cat > "$SHIM/IPC/Cmd.pm" <<'EOF'
package IPC::Cmd;
use strict;
use Exporter 'import';
our @EXPORT_OK = qw(can_run);
sub can_run {
    my ($name) = @_;
    return $name if $name =~ m{/} && -x $name && !-d $name;
    for my $dir (split /:/, $ENV{PATH}) {
        for my $file ("$dir/$name", "$dir/$name.exe") {
            return $file if -x $file && !-d $file;
        }
    }
    return;
}
1;
EOF
    export PERL5LIB="$SHIM${PERL5LIB:+:$PERL5LIB}"
fi

# Pod::Usage only prints help texts.
if ! perl -MPod::Usage -e1 2>/dev/null; then
    mkdir -p "$SHIM/Pod"
    cat > "$SHIM/Pod/Usage.pm" <<'EOF'
package Pod::Usage;
use strict;
use Exporter 'import';
our @EXPORT = qw(pod2usage);
sub pod2usage { die "usage text is not available\n" }
1;
EOF
    case ":${PERL5LIB:-}:" in
        *":$SHIM:"*) ;;
        *) export PERL5LIB="$SHIM${PERL5LIB:+:$PERL5LIB}" ;;
    esac
fi

# Git Bash would turn this into "D:/..." for make, and Perl splits at the colon.
export MSYS2_ENV_CONV_EXCL=PERL5LIB

mkdir -p "$BUILD"
cd "$BUILD"
if [ ! -f Makefile ]; then
    # no-module also links the legacy provider in, which old profiles need.
    # A relative path, because the make of the NDK does not know /c/... paths.
    perl "../$(basename "$SRC")/Configure" "$TARGET" -D__ANDROID_API__=$API \
        no-shared no-module no-tests no-apps no-docs no-engine no-ui-console \
        no-quic no-ssl3 no-comp enable-legacy -fPIC -ffunction-sections -fdata-sections
fi
make -j"$JOBS" build_libs

mkdir -p "$OUT/lib" "$OUT/include"
cp libssl.a libcrypto.a "$OUT/lib/"
cp -r "$SRC/include/openssl" "$OUT/include/"
cp -r include/openssl "$OUT/include/"
rm -f "$OUT"/include/openssl/*.in
cp "$SRC/LICENSE.txt" "$ROOT/app/src/main/cpp/third_party/openssl/LICENSE.txt"
echo "OpenSSL for $ABI installed in $OUT"
