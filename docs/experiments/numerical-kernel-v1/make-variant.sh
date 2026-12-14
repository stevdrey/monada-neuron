#!/usr/bin/env bash
# Builds a disposable copy of the committed core whose StrictMath.sin and StrictMath.cos calls go to another kernel
# (issue #231). The checkout is only read. Never merge the copy.
#
# Usage: make-variant.sh <base|port|math> <new directory>
#
# base copies the sources unchanged, so all three are built the same way. port calls the experimental fdlibm port,
# which is copied into the core package of the variant. math calls Math and changes results.
set -eu

kind="$1"
target="$2"
root="$(git rev-parse --show-toplevel)"
port="$root/monada-neuron-evaluation/src/main/java/monada/neuron/evaluation/numerics/FdlibmTrig.java"
case "$kind" in base|port|math) ;; *) echo "unknown variant: $kind" >&2; exit 2 ;; esac
[ ! -e "$target" ] || { echo "$target exists" >&2; exit 2; }

mkdir -p "$target"
git -C "$root" archive HEAD | tar -x -C "$target"

if [ "$kind" = port ]; then
  package="$target/src/main/java/monada/neuron/numerics"
  mkdir -p "$package"
  sed 's/^package .*/package monada.neuron.numerics;/' "$port" > "$package/FdlibmTrig.java"
fi
if [ "$kind" != base ]; then
  [ "$kind" = port ] && name=monada.neuron.numerics.FdlibmTrig || name=Math
  # Calls only: Javadoc writes the method without an argument list.
  grep -rlE 'StrictMath\.(sin|cos)\(' "$target/src/main/java/monada/neuron" --include='*.java' \
    | grep -v '/numerics/' \
    | xargs sed -i -E "/^ *(\*|\/\/)/! s/StrictMath\.(sin|cos)\(/$name.\1(/g"
fi
echo "$kind: $(diff -r "$root/src/main/java" "$target/src/main/java" | grep -c '^>' || true) changed lines"
