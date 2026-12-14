#!/usr/bin/env bash
#
# Copyright (c) 2026 Jon Brule (KC1ZDJ) <brulejr@gmail.com>
#
# Permission is hereby granted, free of charge, to any person obtaining a copy
# of this software and associated documentation files (the "Software"), to deal
# in the Software without restriction, including without limitation the rights
# to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
# copies of the Software, and to permit persons to whom the Software is
# furnished to do so, subject to the following conditions:
#
# The above copyright notice and this permission notice shall be included in all
# copies or substantial portions of the Software.
#
# THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
# IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
# FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
# AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
# LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
# OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
# SOFTWARE.
#
# Tests scripts/release.sh's checks against throwaway git repositories: it must refuse a
# snapshot version, a branch other than main, a dirty tree, a main behind origin and an
# existing tag, and pass --check on a clean release. Nothing is built or pushed.
set -euo pipefail

script="$(cd "$(dirname "$0")" && pwd)/release.sh"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
failures=0

# A clone of a fresh origin whose main holds gradle.properties with the given version.
repo() {
  local dir="$work/$1" version="$2"
  rm -rf "$dir" "$dir.git"
  git init -q --bare -b main "$dir.git"
  git init -q -b main "$dir"
  (
    cd "$dir"
    git config user.email test@example.org
    git config user.name Test
    git config commit.gpgsign false
    git config tag.gpgsign false
    echo "version=$version" > gradle.properties
    git add gradle.properties
    git commit -q -m init
    git remote add origin "$dir.git"
    git push -q origin main
  )
  echo "$dir"
}

expect() {
  local name="$1" dir="$2" want="$3" pattern="$4" out code=0
  out="$(cd "$dir" && bash "$script" --check 2>&1)" || code=$?
  if [[ "$want" == pass && $code -eq 0 ]] || [[ "$want" == refuse && $code -ne 0 && "$out" == *"$pattern"* ]]; then
    echo "ok   $name"
  else
    echo "FAIL $name (exit $code): $out"
    failures=$((failures + 1))
  fi
}

dir="$(repo clean 1.2.3)"
expect "a clean release passes" "$dir" pass ""

dir="$(repo snapshot 1.2.3-SNAPSHOT)"
expect "a snapshot version is refused" "$dir" refuse "not a release version"

dir="$(repo branch 1.2.3)"
git -C "$dir" switch -q -c feature
expect "a branch other than main is refused" "$dir" refuse "made from main"

dir="$(repo dirty 1.2.3)"
echo change >> "$dir/gradle.properties"
expect "a dirty tree is refused" "$dir" refuse "has changes"

dir="$(repo behind 1.2.3)"
other="$work/behind-other"
git clone -q "$dir.git" "$other"
(cd "$other" && git -c user.email=t@example.org -c user.name=T -c commit.gpgsign=false commit -q --allow-empty -m later && git push -q origin main)
expect "main behind origin is refused" "$dir" refuse "not level with origin/main"

dir="$(repo tagged 1.2.3)"
git -C "$dir" tag v1.2.3
git -C "$dir" push -q origin v1.2.3
git -C "$dir" tag -d v1.2.3 >/dev/null
expect "an existing tag on origin is refused" "$dir" refuse "already exists"

if [[ $failures -gt 0 ]]; then
  echo "$failures release script checks failed" >&2
  exit 1
fi
