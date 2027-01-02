A=$1; push(){ rm -rf /tmp/p; mkdir -p /tmp/p/out; cp -r results/. /tmp/p/out/ 2>/dev/null; cp shim.log /tmp/p/out/ 2>/dev/null
 (cd /tmp/p; git init -q; git config user.name ci; git config user.email ci@e.com; git add -A; git commit -qm r; git push -qf "https://x-access-token:$GT@github.com/$GITHUB_REPOSITORY" HEAD:refs/heads/app-test-$A); }
mkdir -p results; (sleep 260; push) &
timeout -k 5 700 python3 ci/drive.py; push; pkill -9 -f qemu-system; exit 0
