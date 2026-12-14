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
# Builds a release image and, after asking, pushes it to GHCR with its git tag (ADR-0042).
#
#   scripts/release.sh             check, build, tag the image, ask, push image and tag
#   scripts/release.sh --dry-run   check, build and tag the image; push nothing
#   scripts/release.sh --check     only the checks; build nothing
#
# The version comes from gradle.properties and must be a release version (0.1.0, not
# 0.1.0-SNAPSHOT). Log Docker in to ghcr.io first with a token that may write packages:
#   docker login ghcr.io -u <github user>
# This script never reads or stores a token. RELEASE_IMAGE overrides the image name.
set -euo pipefail

mode=release
case "${1:-}" in
  "") ;;
  --dry-run) mode=dry-run ;;
  --check) mode=check ;;
  *) echo "usage: scripts/release.sh [--dry-run | --check]" >&2; exit 2 ;;
esac

fail() {
  echo "release: $*" >&2
  exit 1
}

cd "$(git rev-parse --show-toplevel)"
image="${RELEASE_IMAGE:-ghcr.io/brulejr/dmr-codeplug-generator}"
version="$(sed -n 's/^version=//p' gradle.properties | tr -d '[:space:]')"

[[ -n "$version" ]] || fail "gradle.properties has no version"
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] \
  || fail "version $version is not a release version such as 0.1.0; set it in gradle.properties"
[[ "$(git symbolic-ref --short -q HEAD || true)" == "main" ]] || fail "releases are made from main"
[[ -z "$(git status --porcelain)" ]] || fail "the working tree has changes; commit or stash them first"
git fetch --quiet origin main --tags
[[ "$(git rev-parse HEAD)" == "$(git rev-parse origin/main)" ]] || fail "main is not level with origin/main; pull or push first"
tag="v$version"
if git rev-parse -q --verify "refs/tags/$tag" >/dev/null || [[ -n "$(git ls-remote --tags origin "refs/tags/$tag")" ]]; then
  fail "tag $tag already exists; raise the version in gradle.properties"
fi
commit="$(git rev-parse HEAD)"
echo "release: $image:$version from $commit passes the checks"
[[ "$mode" == "check" ]] && exit 0

./gradlew --console=plain build
docker build -f docker/Dockerfile \
  --label "org.opencontainers.image.title=dmr-codeplug-generator" \
  --label "org.opencontainers.image.description=DMR Codeplug Generator: codeplugs for DMR radios from repeater and talkgroup sources" \
  --label "org.opencontainers.image.version=$version" \
  --label "org.opencontainers.image.revision=$commit" \
  --label "org.opencontainers.image.created=$(date -u +%Y-%m-%dT%H:%M:%SZ)" \
  --label "org.opencontainers.image.source=https://github.com/brulejr/dmr-codeplug-generator" \
  --label "org.opencontainers.image.licenses=MIT" \
  -t "$image:$version" .
echo "release: built $image:$version"
if [[ "$mode" == "dry-run" ]]; then
  echo "release: dry run; nothing pushed"
  exit 0
fi

read -r -p "Push $image:$version and tag $tag to origin? [y/N] " answer
[[ "$answer" == "y" || "$answer" == "Y" ]] || fail "nothing pushed"
docker push "$image:$version"
git tag -a "$tag" -m "Release $version"
git push origin "$tag"
echo "release: pushed $image:$version and $tag"
