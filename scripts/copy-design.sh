#!/bin/sh
# The look of the Android apps, in design/, has its home in this repository. LazyDroid Companion has an identical copy.
# Run this after a change, with the folder of its repository. Its checks compare the copy with the commit that is noted there.
set -eu
target=${1:?Usage: scripts/copy-design.sh <folder of lazy-droid-companion>}
cd "$(dirname "$0")/.."
if [ ! -f "$target/settings.gradle.kts" ] || ! grep -q lazy-droid-companion "$target/settings.gradle.kts"; then
  echo "$target isn't the repository of LazyDroid Companion." >&2
  exit 1
fi
if [ -n "$(git status --porcelain -- design)" ]; then
  echo "Commit the changes in design/ first." >&2
  exit 1
fi
rm -rf "$target/design"
mkdir "$target/design"
git archive HEAD:design | tar -x -C "$target/design"
git log -1 --format=%H -- design > "$target/design-commit.txt"
echo "Copied design/ as of $(cat "$target/design-commit.txt")."
