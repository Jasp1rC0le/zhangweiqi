#!/usr/bin/env python3
"""
Apply flagship GitHub profile & repository polish for Jasp1rC0le using authenticated `gh` CLI.
Run once after `gh auth login -w`:
  python3 scripts/apply-github-profile.py
"""
import base64
import json
import os
import subprocess
import sys

OWNER = "Jasp1rC0le"
MAIN_REPO = "zhangweiqi"

PROFILE_PAYLOAD = {
    "name": "张炜奇 (Jasper Cole)",
    "bio": "Full-Stack Engineer & Product Builder · Creator of Campthink (campthink.cn) · Java / Vue 3 / AI Agents",
    "blog": "https://campthink.cn",
    "location": "Tianjin, China",
}

REPO_PAYLOAD = {
    "description": "Campthink — AI campus assistant & four-portal teaching attendance platform (Spring Boot 4 · Vue 3 · Apple HIG · RAG · Academic Sync)",
    "homepage": "https://campthink.cn",
    "has_issues": True,
    "has_wiki": False,
}

REPO_TOPICS = {
    "names": [
        "campthink",
        "ai-assistant",
        "spring-boot",
        "vue3",
        "vite",
        "java17",
        "rag",
        "campus-platform",
        "attendance-system",
        "apple-hig",
    ]
}

PROFILE_README = """<div align="center">

# Hi, I'm 张炜奇 (Jasper Cole)

**Full-Stack Engineer · AI Product Builder · Creator of [Campthink](https://campthink.cn)**

[![Website](https://img.shields.io/badge/Campthink-campthink.cn-0071E3?style=flat-square&logo=safari&logoColor=white)](https://campthink.cn)
[![GitHub](https://img.shields.io/badge/GitHub-Jasp1rC0le-1D1D1F?style=flat-square&logo=github&logoColor=white)](https://github.com/Jasp1rC0le)

</div>

---

### About Me

- Building **[Campthink](https://campthink.cn)** — a production campus AI assistant & four-portal teaching attendance platform (Student / Teacher / Leadership / Admin) serving real university courses.
- Focused on **full-stack architecture**, **pragmatic AI agent workflows**, **security & permission boundaries**, and **clean Apple HIG interface craft**.
- Shipping daily with automated verification (`3,950+` backend, frontend, and deployment contract tests) and zero-downtime release pipelines.

### Featured Project

| Project | Highlights | Stack |
| --- | --- | --- |
| **[Campthink (`zhangweiqi`)](https://github.com/Jasp1rC0le/zhangweiqi)** | Production AI campus assistant (RAG + streaming + voice), four-portal attendance & leave workflow, real-time exam/grade academic sync, and full Apple HIG redesign | `Java 17` · `Spring Boot 4` · `Vue 3` · `Vite` · `MySQL 8` · `Caddy` |

### Tech Stack

![Java](https://img.shields.io/badge/Java_17-ED8B00?style=flat-square&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot_4-6DB33F?style=flat-square&logo=springboot&logoColor=white)
![Vue.js](https://img.shields.io/badge/Vue_3-4FC08D?style=flat-square&logo=vuedotjs&logoColor=white)
![Vite](https://img.shields.io/badge/Vite-646CFF?style=flat-square&logo=vite&logoColor=white)
![MySQL](https://img.shields.io/badge/MySQL_8-4479A1?style=flat-square&logo=mysql&logoColor=white)
![Linux](https://img.shields.io/badge/Linux_%2F_Caddy-1D1D1F?style=flat-square&logo=linux&logoColor=white)
![Python](https://img.shields.io/badge/Python-3776AB?style=flat-square&logo=python&logoColor=white)

### Engineering Principles

- **Verify before claiming**: automated tests, static analysis, and real production checks over assumptions.
- **Explicit over magical**: draft-and-save workflows, reversible actions, and clear permission boundaries.
- **Calm, focused UI**: remove visual noise, keep typography and hierarchy crisp across desktop and mobile.
"""


def gh_api(endpoint, method="GET", body=None, allow_fail=False):
    cmd = ["gh", "api", endpoint, "--method", method, "-H", "Accept: application/vnd.github+json"]
    inp = None
    if body is not None:
        cmd.extend(["--input", "-"])
        inp = json.dumps(body, ensure_ascii=False)
    env = os.environ.copy()
    proc = subprocess.run(cmd, input=inp, text=True, capture_output=True, env=env)
    if proc.returncode != 0:
        if allow_fail:
            return None
        print(f"ERROR calling {method} {endpoint}:\n{proc.stderr}", file=sys.stderr)
        sys.exit(proc.returncode)
    return json.loads(proc.stdout) if proc.stdout.strip() else {}


def main():
    check = subprocess.run(["gh", "auth", "status"], text=True, capture_output=True)
    if check.returncode != 0:
        print("GitHub CLI is not authenticated yet. Run: gh auth login -w", file=sys.stderr)
        sys.exit(1)

    print("1/4 Updating GitHub profile metadata...")
    gh_api("/user", method="PATCH", body=PROFILE_PAYLOAD)

    print(f"2/4 Updating {OWNER}/{MAIN_REPO} description & homepage...")
    gh_api(f"/repos/{OWNER}/{MAIN_REPO}", method="PATCH", body=REPO_PAYLOAD)

    print(f"3/4 Setting curated topics on {OWNER}/{MAIN_REPO}...")
    gh_api(f"/repos/{OWNER}/{MAIN_REPO}/topics", method="PUT", body=REPO_TOPICS)

    print(f"4/4 Ensuring profile README repository {OWNER}/{OWNER}...")
    existing = gh_api(f"/repos/{OWNER}/{OWNER}", method="GET", allow_fail=True)
    if existing is None:
        gh_api(
            "/user/repos",
            method="POST",
            body={
                "name": OWNER,
                "description": "Developer profile README for 张炜奇 (Jasper Cole)",
                "private": False,
                "auto_init": True,
            },
        )
    readme_meta = gh_api(f"/repos/{OWNER}/{OWNER}/contents/README.md", method="GET", allow_fail=True)
    put_body = {
        "message": "docs: polish GitHub profile README",
        "content": base64.b64encode(PROFILE_README.encode("utf-8")).decode("ascii"),
    }
    if isinstance(readme_meta, dict) and readme_meta.get("sha"):
        put_body["sha"] = readme_meta["sha"]
    gh_api(f"/repos/{OWNER}/{OWNER}/contents/README.md", method="PUT", body=put_body)

    print(f"DONE! Visit https://github.com/{OWNER} and https://github.com/{OWNER}/{MAIN_REPO}")


if __name__ == "__main__":
    main()
