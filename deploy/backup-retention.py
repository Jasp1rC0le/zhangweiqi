#!/usr/bin/env python3
"""Keep recent restore points and compact older intra-day application snapshots."""

import argparse
from datetime import datetime, timedelta, timezone
import json
from pathlib import Path
import re
import shutil
import subprocess
from zoneinfo import ZoneInfo

ROOT = Path("/var/backups/campthink/daily")
LATEST = ROOT.parent / "last-success.json"
NAME = re.compile(r"snapshot-(\d{8}T\d{6}Z)-[a-f0-9]{6}")
COMPLETE = b"Campthink application snapshot v1\n"
VERIFY = [
    "/usr/bin/node", "/opt/campus-ai/app-backup.mjs", "verify",
    "--key", "/etc/campus-ai/backup-keys/rollout-20261027.key",
]


def snapshots(root, now):
    result = []
    for path in root.iterdir():
        match = NAME.fullmatch(path.name)
        if not match or path.is_symlink() or not path.is_dir():
            continue
        marker = path / "COMPLETE"
        if marker.is_symlink() or not marker.is_file() or marker.read_bytes() != COMPLETE:
            continue
        created = datetime.strptime(match[1], "%Y%m%dT%H%M%SZ").replace(tzinfo=timezone.utc)
        if created <= now:
            result.append((created, path))
    return sorted(result, reverse=True)


def retention(rows, latest, now):
    keep = {latest}
    buckets = set()
    for created, path in rows:
        local = created.astimezone(ZoneInfo("Asia/Shanghai"))
        bucket = (local.date(), local.hour // 6)
        if bucket not in buckets or now - created < timedelta(hours=36):
            keep.add(path)
        buckets.add(bucket)
    return keep


def main(apply):
    if ROOT.resolve(strict=True) != ROOT or LATEST.is_symlink():
        raise RuntimeError("Unexpected snapshot location")
    latest = Path(json.loads(LATEST.read_text())["snapshot"])
    now = datetime.now(timezone.utc)
    rows = snapshots(ROOT, now)
    if not rows or rows[0][1] != latest or now - rows[0][0] > timedelta(hours=30):
        raise RuntimeError("No recent complete backup to protect")
    keep = retention(rows, latest, now)
    remove = [path for _, path in rows if path not in keep]
    before = shutil.disk_usage(ROOT).free
    if apply and remove:
        # Authenticate the ciphertext and its internal manifest before dropping restore points.
        for path in sorted(keep):
            subprocess.run([*VERIFY, "--from", str(path)], check=True, stdout=subprocess.DEVNULL, timeout=45)
        # A newer backup appearing during verification can change the newest remaining point.
        if Path(json.loads(LATEST.read_text())["snapshot"]) != latest:
            raise RuntimeError("A backup completed during verification; retry at the next run")
        for path in remove:
            if path.is_symlink() or path.resolve(strict=True) != path:
                raise RuntimeError("Snapshot location changed")
            shutil.rmtree(path)
    return {"applied": apply, "kept": len(keep), "rotationCandidates": len(remove),
            "freeBeforeMiB": before // 2**20, "freeAfterMiB": shutil.disk_usage(ROOT).free // 2**20}


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--apply", action="store_true")
    print(json.dumps(main(parser.parse_args().apply)))
