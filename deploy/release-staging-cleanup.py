#!/usr/bin/env python3
"""Remove redundant uploads once the published release is on disk."""

import argparse
from collections import Counter
from contextlib import contextmanager
import errno
import fcntl
from hashlib import file_digest
import json
import os
from pathlib import Path
import pwd
import re
import shutil
import stat

STAGING = Path("/home/ubuntu")
RELEASES = Path("/opt/campus-ai/releases")
LOCK = Path("/run/lock/campus-ai-deploy.lock")
STAGE_NAME = re.compile(r"campthink-([A-Za-z0-9][A-Za-z0-9.-]{0,99})-publish")


@contextmanager
def directory(path, parent=None):
    fd = os.open(path, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW, dir_fd=parent)
    try:
        yield fd
    finally:
        os.close(fd)


def open_regular(path, parent=None):
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK, dir_fd=parent)
    if not stat.S_ISREG(os.fstat(fd).st_mode):
        os.close(fd)
        raise ValueError("Expected a regular file")
    return os.fdopen(fd, "rb")


def signature(info):
    return info.st_dev, info.st_ino, info.st_size, info.st_mtime_ns, info.st_ctime_ns


def duplicate(staging, releases, installed_path, apply, staging_owner, release_owner):
    try:
        with open_regular("candidate.jar", staging) as upload:
            uploaded = os.fstat(upload.fileno())
            if uploaded.st_uid != staging_owner or uploaded.st_nlink != 1:
                return "unexpected-upload", 0
            with open_regular("deployment-result.json", staging) as result:
                receipt = json.loads(result.read(65536))
            if (not isinstance(receipt, dict) or receipt.get("version") != installed_path.parent.name
                    or receipt.get("phase") != "published" or receipt.get("ready") is not True
                    or receipt.get("backend") != str(installed_path)):
                return "unpublished", 0
            expected = receipt.get("jarSha256")
            if not isinstance(expected, str) or not re.fullmatch(r"[0-9a-f]{64}", expected):
                return "invalid-digest", 0
            with directory(installed_path.parent.name, releases) as installed, open_regular("server.jar", installed) as release:
                deployed = os.fstat(release.fileno())
                if (deployed.st_uid != release_owner or deployed.st_mode & 0o022
                        or uploaded.st_size != deployed.st_size or not deployed.st_size):
                    return "different-release", 0
                if file_digest(release, "sha256").hexdigest() != expected or file_digest(upload, "sha256").hexdigest() != expected:
                    return "different-digest", 0
                # The deploy lock protects the installed path and all cooperating publishers.
                if (signature(os.stat("server.jar", dir_fd=installed, follow_symlinks=False)) != signature(deployed)
                        or signature(os.stat("candidate.jar", dir_fd=staging, follow_symlinks=False)) != signature(uploaded)):
                    return "files-changed", 0
                if apply:
                    os.unlink("candidate.jar", dir_fd=staging)
            return "verified", uploaded.st_blocks * 512
    except FileNotFoundError:
        return "missing-file", 0
    except (ValueError, NotADirectoryError):
        return "invalid-file", 0
    except OSError as error:
        if error.errno == errno.ELOOP:
            return "symlink", 0
        raise


def compact(staging_root, releases_root, lock_path, *, apply=False, staging_owner, release_owner=0):
    report = {"mode": "apply" if apply else "preview", "status": "ok",
              "verified": 0, "removed": 0, "verifiedBytes": 0, "skipped": {}}
    before = shutil.disk_usage(staging_root).free
    report["freeBeforeMiB"] = before // 2**20
    try:
        lock = open_regular(lock_path)
    except FileNotFoundError:
        report["status"] = "no-deploy-lock"
        return report
    with lock:
        if os.fstat(lock.fileno()).st_uid != release_owner:
            raise RuntimeError("Unexpected deployment lock owner")
        try:
            fcntl.flock(lock, (fcntl.LOCK_EX if apply else fcntl.LOCK_SH) | fcntl.LOCK_NB)
        except BlockingIOError:
            report["status"] = "deployment-in-progress"
            return report
        skipped = Counter()
        with directory(staging_root) as stages, directory(releases_root) as releases:
            for name in sorted(os.listdir(stages)):
                match = STAGE_NAME.fullmatch(name)
                if not match:
                    continue
                version = match[1]
                try:
                    with directory(name, stages) as staging:
                        stage_info = os.fstat(staging)
                        if stage_info.st_uid != staging_owner or stage_info.st_mode & 0o022:
                            skipped["unexpected-stage"] += 1
                            continue
                        state, size = duplicate(staging, releases, releases_root / version / "server.jar",
                                                apply, staging_owner, release_owner)
                except OSError as error:
                    if error.errno not in (errno.ENOENT, errno.ENOTDIR, errno.ELOOP, errno.EACCES):
                        raise
                    state, size = "invalid-stage", 0
                if state == "verified":
                    report["verified"] += 1
                    report["verifiedBytes"] += size
                else:
                    skipped[state] += 1
        report["skipped"] = dict(skipped)
        if apply:
            report["removed"] = report["verified"]
    report["freeAfterMiB"] = shutil.disk_usage(staging_root).free // 2**20
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()
    result = compact(STAGING, RELEASES, LOCK, apply=args.apply, staging_owner=pwd.getpwnam("ubuntu").pw_uid)
    print(json.dumps(result, sort_keys=True))
