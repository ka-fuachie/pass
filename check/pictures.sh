#!/bin/sh
# Puts shots/, the pictures and films, on a branch of its own, in place of what was there.
set -e
cd "$(dirname "$0")/.."
[ -d shots ] || exit 0
git log -1 --format='%h %s' > shots/from.txt
git checkout -q --orphan pictures
git rm -rfq --cached .
git add -f shots
git -c user.name=pass -c user.email=pass@localhost commit -qm "Pictures of $(cat shots/from.txt)"
git push -qf origin "pictures:$1"
